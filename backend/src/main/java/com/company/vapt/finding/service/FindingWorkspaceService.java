package com.company.vapt.finding.service;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingEvent;
import com.company.vapt.finding.entity.FindingComment;
import com.company.vapt.finding.entity.FindingRemediationAction;
import com.company.vapt.finding.repository.FindingEventRepository;
import com.company.vapt.finding.repository.FindingRemediationActionRepository;

import com.company.vapt.common.response.PageResponse;
import com.company.vapt.common.exception.ResourceNotFoundException;
import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.finding.dto.response.CommentGroupDto;
import com.company.vapt.finding.dto.response.CommentIpDto;
import com.company.vapt.finding.dto.response.CommentApplicationDto;
import com.company.vapt.finding.repository.*;
import com.company.vapt.user.domain.AppUser;
import com.company.vapt.user.repository.AppUserRepository;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.domain.ReportSectionRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Clob;
import java.sql.SQLException;
import java.sql.Timestamp;
import org.springframework.data.domain.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class FindingWorkspaceService {
    private static final Set<String> SECTIONS = Set.of("gcp_va", "internal_va", "wiz_va", "verizon_network_pt", "verizon_gcp_pt", "appsec_findings_pt");
    private static final Set<String> SORT_FIELDS = Set.of("observedAt", "sourceRowNumber", "riskRating", "severity",
            "appTag", "applicationName", "ipAddress", "environment");
    private final FindingReadRepository findingReads; private final FindingRemediationActionRepository actions; private final FindingEventRepository events;
    private final FindingCommentRepository comments;
    private final AppUserRepository users; private final ReportSectionRegistry sections;
    private final PerformanceTimer timer; private final MeterRegistry meters; private final ObjectMapper json=JsonMapper.builder().build();
    public FindingWorkspaceService(FindingReadRepository findingReads, FindingRemediationActionRepository actions, FindingEventRepository events,
            FindingCommentRepository comments,
            AppUserRepository users, ReportSectionRegistry sections, PerformanceTimer timer, MeterRegistry meters) {
        this.findingReads=findingReads; this.actions=actions; this.events=events; this.comments=comments; this.users=users; this.sections=sections; this.timer=timer; this.meters=meters;
    }

    @Transactional(readOnly=true)
    public PageResponse<FindingRowDto> data(String sectionId, Authentication auth, int page, int size,
            String sort, String direction, String ip, String application, String appTag, String riskRating,
            String compliance, String environment, String query) {
        return data(sectionId,auth,page,size,sort,direction,ip,application,appTag,riskRating,null,compliance,environment,query);
    }

    @Transactional(readOnly=true)
    public PageResponse<FindingRowDto> data(String sectionId, Authentication auth, int page, int size,
            String sort, String direction, String ip, String application, String appTag, String riskRating,
            String severity, String compliance, String environment, String query) {
        String section=resolve(sectionId); UserContext user=context(auth);
        String requestedSort=sort==null||sort.isBlank()?"observedAt":sort;
        if(!SORT_FIELDS.contains(requestedSort)) throw new ValidationException("Unsupported finding sort field");
        String property=switch (requestedSort) {
            case "riskRating" -> "riskRating"; case "severity" -> "severity"; case "appTag" -> "appTag";
            case "applicationName" -> "applicationName"; case "ipAddress" -> "ipAddress"; case "environment" -> "environment";
            case "sourceRowNumber" -> "sourceRecord.sourceRowNumber"; default -> "observedAt";
        };
        String order="asc".equalsIgnoreCase(direction)?"asc":"desc";
        // Internal callers (notably streaming export) can read larger bounded pages. The HTTP
        // controller separately caps interactive requests at 100 rows.
        Pageable pageable=PageRequest.of(Math.max(0,page),Math.max(1,Math.min(1000,size)));
        long started=System.nanoTime();
        Page<FindingRowDto> found=findingReads.findCurrentPage(section,user.admin,user.userId,blankToNull(ip),blankToNull(application),blankToNull(appTag),blankToNull(riskRating),blankToNull(compliance),blankToNull(environment),blankToNull(query),blankToNull(severity),property,order,pageable);
        List<UUID> ids=found.getContent().stream().map(FindingRowDto::findingId).filter(Objects::nonNull).toList();
        Map<UUID,FindingRemediationAction> latestStatus=new HashMap<>();
        Map<UUID,FindingRemediationAction> latestDate=new HashMap<>();
        Map<UUID,FindingComment> latestComments=new HashMap<>();
        if(!ids.isEmpty()) comments.findLatestActiveByFindingIds(section,ids).forEach(comment -> latestComments.put(comment.getFinding().getId(),comment));
        Map<String,String> commentActorNames=actorDisplayNames(latestComments.values().stream().map(FindingComment::getActorUserId).toList());
        if(!ids.isEmpty()) actions.findByFindingIdIn(ids).forEach(a->{
            UUID id=a.getFinding().getId();
            if("REMEDIATION_DATE".equals(a.getActionType())) latestDate.merge(id,a,FindingWorkspaceService::newer);
            else latestStatus.merge(id,a,FindingWorkspaceService::newer);
        });
        Page<FindingRowDto> result=found.map(o->{
            UUID id=o.findingId();
            FindingRemediationAction status=id==null?null:latestStatus.get(id), date=id==null?null:latestDate.get(id);
            String statusValue=status==null?null:"ALREADY_REMEDIATED".equals(status.getActionType())?"REMEDIATED":status.getActionType();
            FindingComment comment=id==null?null:latestComments.get(id);
            return new FindingRowDto(o.findingId(),o.sourceUid(),o.importBatchId(),o.sourceRowNumber(),
                    o.classification(),o.lifecycleState(),o.observedAt(),o.type(),o.port(),o.riskScore(),
                    o.riskRating(),o.complianceStatus(),o.severity(),o.results(),o.targets(),o.displayName(),
                    o.appTag(),o.ipAddress(),o.applicationName(),o.environment(),o.ownedBy(),o.applicationId(),
                    o.ownerEmail(),o.cm4(),o.cm5(),o.cm6(),o.planApplicationOwner1(),o.planApplicationOwner2(),
                    statusValue,date==null?null:date.getSelectedDate(),
                    comment==null?null:comment.getCommentText(),comment==null?null:commentActorNames.get(comment.getActorUserId()),
                    comment==null?null:comment.getCreatedAt(),o.sourceValues(),o.asset(),o.publicFacingApplication());
        });
        duration("data.search.total",section,"SUCCESS",started); meters.counter("data.search.rows","section",section).increment(result.getNumberOfElements());
        return PageResponse.from(result);
    }

    @Transactional(readOnly=true)
    public List<FindingReadRepository.DateCoverage> coverage(String sectionId,Authentication auth,String application,String tag,
            String risk,String compliance,String environment,String asset,String publicFacing) {
        String section=resolve(sectionId);
        UserContext user=context(auth);
        return findingReads.coverage(section,user.admin(),user.userId(),application,tag,risk,compliance,environment,asset,publicFacing);
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public DashboardDto dashboard(String sectionId, Authentication auth,String application,String appTag,String riskRating,String compliance,String environment,String asset,String publicFacing) {
        String section=resolve(sectionId); UserContext user=context(auth); Instant now=Instant.now(); long started=System.nanoTime();
        var f=FindingFilterSpecification.builder().reportType(section).scope(user.admin,user.userId)
                .application(application).appTag(appTag).riskRating(riskRating).compliance(compliance)
                .environment(environment).asset(asset).publicFacing(publicFacing).build().toSpecification();
        Map<String,List<Object[]>> openAggregates=findingReads.aggregateOpenDashboardColumns(section,
                f.admin(),f.userId(),f.application(),f.appTag(),f.riskRating(),f.compliance(),f.environment(),f.asset(),f.publicFacing());
        Map<String,Long> risk=aggregate(openAggregates.get("riskRating"));
        Map<String,Long> complianceCounts=aggregate(openAggregates.get("complianceStatus"));
        Map<String,Long> apps=aggregate(openAggregates.get("applicationName"));
        Map<String,Long> tags=aggregate(openAggregates.get("appTag"));
        Map<String,Long> env=aggregate(openAggregates.get("environment"));
        Map<String,Long> scores=aggregate(openAggregates.get("riskScore"));
        Map<String,Long> severity=aggregate(openAggregates.get("severity"));
        Map<String,Long> assets=aggregate(openAggregates.get("asset"));
        Map<String,Long> publicFacingCounts=aggregate(openAggregates.get("publicFacingApplication"));
        Map<String,Long> lifecycle=aggregate(findingReads.aggregateLifecycle(section,f.admin(),f.userId(),f.application(),f.appTag(),f.riskRating(),f.compliance(),f.environment(),f.asset(),f.publicFacing()));
        Map<String,Long> remediation=aggregate(findingReads.aggregateCurrentActions(section,f.admin(),f.userId(),f.application(),f.appTag(),f.riskRating(),f.compliance(),f.environment(),f.asset(),f.publicFacing()));
        long activeStatuses=remediation.values().stream().mapToLong(Long::longValue).sum();
        remediation.put("NOT_STARTED",lifecycle.getOrDefault("OPEN",0L)-activeStatuses);
        DashboardConsistencyValidator.validate(section, lifecycle, List.of(risk, complianceCounts, apps, tags, env,
                scores, severity, assets, publicFacingCounts));
        duration("dashboard.summary.total",section,"SUCCESS",started);
        return new DashboardDto(section,now,lifecycle.getOrDefault("OPEN",0L),lifecycle.getOrDefault("CLOSED",0L),null,null,null,risk,complianceCounts,apps,tags,env,scores,severity,remediation,assets,publicFacingCounts);
    }

    @Transactional(readOnly=true)
    public Map<String,List<String>> filterOptions(String sectionId, Authentication auth) {
        String section = resolve(sectionId);
        UserContext user = context(auth);
        return findingReads.filterOptions(section, user.admin(), user.userId());
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResponse<FindingRowDto> history(String sectionId, Authentication auth, Instant asOf, int page, int size) {
        String section=resolve(sectionId); UserContext user=context(auth); Instant point=asOf==null?Instant.now():asOf;
        Page<FindingRowDto> found=findingReads.findLatestAsOf(section,point,user.admin,user.userId,PageRequest.of(Math.max(0,page),Math.max(1,Math.min(100,size)),Sort.by("observedAt").descending().and(Sort.by("id").ascending())));
        List<UUID> ids=found.getContent().stream().map(FindingRowDto::findingId).filter(Objects::nonNull).toList();
        Map<UUID,FindingRemediationAction> latest=new HashMap<>();
        if(!ids.isEmpty()) actions.findByFindingIdIn(ids).stream().filter(a->!a.getCreatedAt().isAfter(point)).forEach(a->latest.merge(a.getFinding().getId(),a,(x,y)->x.getCreatedAt().isAfter(y.getCreatedAt())?x:y));
        Map<UUID,FindingEvent> lifecycleEvents=new HashMap<>();
        if(!ids.isEmpty()) events.findByFindingIdInAndEventTypeIn(ids,List.of("CLOSED","REOPENED")).stream()
                .filter(e->!e.getOccurredAt().isAfter(point))
                .forEach(e->lifecycleEvents.merge(e.getFinding().getId(),e,
                        (previous,next)->previous.getOccurredAt().isAfter(next.getOccurredAt())?previous:next));
        return PageResponse.from(found.map(o->{ FindingRemediationAction a=o.findingId()==null?null:latest.get(o.findingId());
            FindingRowDto row=new FindingRowDto(o.findingId(),o.sourceUid(),o.importBatchId(),o.sourceRowNumber(),
                    o.classification(),o.lifecycleState(),o.observedAt(),o.type(),o.port(),o.riskScore(),
                    o.riskRating(),o.complianceStatus(),o.severity(),o.results(),o.targets(),o.displayName(),
                    o.appTag(),o.ipAddress(),o.applicationName(),o.environment(),o.ownedBy(),o.applicationId(),
                    o.ownerEmail(),o.cm4(),o.cm5(),o.cm6(),o.planApplicationOwner1(),o.planApplicationOwner2(),
                    a==null?null:a.getActionType(),a==null?null:a.getSelectedDate(),null,null,null,
                    o.sourceValues(),o.asset(),o.publicFacingApplication());
            FindingEvent event=o.findingId()==null?null:lifecycleEvents.get(o.findingId());
            return o.findingId()==null?row:row.withLifecycleState(event!=null&&"CLOSED".equals(event.getEventType())?"CLOSED":"OPEN"); }));
    }

    @Transactional(readOnly=true)
    public PageResponse<CommentIpDto> commentIps(String sectionId, Authentication auth, int page, int size) {
        long started=System.nanoTime();
        String section=resolve(sectionId); UserContext user=context(auth);
        requireCommentsEnabled(section);
        Page<Object[]> rows=findingReads.commentIpGroups(section,user.admin,user.userId,
                PageRequest.of(Math.max(0,page),Math.max(1,Math.min(100,size))));
        PageResponse<CommentIpDto> result=PageResponse.from(rows.map(r->new CommentIpDto(Objects.toString(r[0],""),number(r[1]))));
        duration("comments.hierarchy.total",section,"SUCCESS",started);
        return result;
    }

    @Transactional(readOnly=true)
    public CommentIpSummary commentIpSummary(String sectionId, Authentication auth) {
        String section=resolve(sectionId); UserContext user=context(auth);
        requireCommentsEnabled(section);
        long[] counts=findingReads.commentIpSummary(section,user.admin(),user.userId());
        return new CommentIpSummary(counts[0],counts[1]);
    }

    @Transactional(readOnly=true)
    public PageResponse<CommentApplicationDto> commentApplications(String sectionId, String ipAddress,
            Authentication auth, int page, int size) {
        long started=System.nanoTime();
        String section=resolve(sectionId); UserContext user=context(auth);
        requireCommentsEnabled(section);
        if(blankToNull(ipAddress)==null) throw new ValidationException("IP address is required");
        Page<Object[]> rows=findingReads.commentApplicationGroups(section,ipAddress.trim(),user.admin,user.userId,
                PageRequest.of(Math.max(0,page),Math.max(1,Math.min(100,size))));
        PageResponse<CommentApplicationDto> result=PageResponse.from(rows.map(r->new CommentApplicationDto(Objects.toString(r[0],""),number(r[1]))));
        duration("comments.hierarchy.total",section,"SUCCESS",started);
        return result;
    }

    @Transactional(readOnly=true)
    public PageResponse<CommentGroupDto> commentGroups(String sectionId,Authentication auth,int page,int size,
            String ip,String application,String appTag,String riskRating,String severity,String compliance,String environment,String query) {
        long started=System.nanoTime();
        String section=resolve(sectionId); UserContext user=context(auth);
        Page<Object[]> rows=findingReads.pivotGroups(section,user.admin,user.userId,blankToNull(ip),blankToNull(application),blankToNull(appTag),blankToNull(riskRating),blankToNull(severity),blankToNull(compliance),blankToNull(environment),blankToNull(query),PageRequest.of(Math.max(0,page),Math.max(1,Math.min(100,size))));
        List<String> appTags=rows.getContent().stream().map(row->Objects.toString(row[2],"")).filter(tag->!tag.isBlank()).distinct().toList();
        Map<String,Map<String,Boolean>> bulkAvailable=appTags.isEmpty()?Map.of():actions.bulkAvailability(section,user.admin(),user.userId(),
                blankToNull(ip),blankToNull(application),appTags);
        Map<String,String> commentActorNames=actorDisplayNames(rows.getContent().stream().map(row->row[10]).filter(Objects::nonNull).map(Objects::toString).toList());
        record Group(String ip,String application,String tag) {}
        Map<Group,List<String>> remediation=new HashMap<>();
        Map<Group,Long> categorizedFindings=new HashMap<>();
        if(!appTags.isEmpty()) actions.summarizeCurrentByAppTags(section,user.admin,user.userId,appTags,
                blankToNull(ip),blankToNull(application),blankToNull(appTag),blankToNull(riskRating),blankToNull(severity),
                blankToNull(compliance),blankToNull(environment),blankToNull(query)).forEach(actionRow->{
            Group key=new Group((String)actionRow[0],(String)actionRow[1],(String)actionRow[2]);
            String type=(String)actionRow[3];
            long count=number(actionRow[5]);
            categorizedFindings.merge(key,count,Long::sum);
            String summary=("ALREADY_REMEDIATED".equals(type)?"REMEDIATED":type).replace('_',' ')+" ("+count+")";
            if("REMEDIATION_DATE".equals(type)&&actionRow[4]!=null)
                summary="Remediation Date: "+actionRow[4]+" ("+count+")";
            remediation.computeIfAbsent(key,ignored->new ArrayList<>()).add(summary);
        });
        PageResponse<CommentGroupDto> result=PageResponse.from(rows.map(r->{
            String tag=Objects.toString(r[2],"");
            Group key=new Group(Objects.toString(r[0],""),Objects.toString(r[1],""),tag);
            List<String> summary=new ArrayList<>(remediation.getOrDefault(key,List.of()));
            long notStarted=Math.max(0,number(r[7])-categorizedFindings.getOrDefault(key,0L));
            if(notStarted>0) summary.add("NOT STARTED ("+notStarted+")");
            if(summary.isEmpty()) summary.add("NOT STARTED ("+number(r[7])+")");
            return new CommentGroupDto(Objects.toString(r[0],""),Objects.toString(r[1],""),tag,
                    number(r[3]),number(r[4]),number(r[5]),number(r[6]),number(r[7]),number(r[8]),
                    textValue(r[9]),commentActorNames.get(Objects.toString(r[10],"")),instantValue(r[11]),String.join(" · ",summary),
                    Boolean.TRUE.equals(r[12]),bulkAvailable.getOrDefault(tag,Map.of()));
        }));
        duration("comments.hierarchy.total",section,"SUCCESS",started);
        return result;
    }

    public java.util.stream.Stream<FindingRowDto> exportRows(String section,Authentication auth,ReportExportService.Filters filters) {
        UserContext user=context(auth);
        if (!users.findById(user.userId()).map(u -> Set.of("ADMIN","USER").contains(u.getRole()) && "ACTIVE".equals(u.getStatus())).orElse(false))
            throw new ValidationException("Export unavailable for this account");
        return findingReads.exportRows(ReportType.valueOf(section),user.admin(),user.userId(),filters);
    }

    public UserContext context(Authentication auth) {
        if(auth==null || auth.getName()==null) throw new org.springframework.security.access.AccessDeniedException("Authentication required");
        AppUser user=users.findByEmail(auth.getName().trim().toLowerCase(Locale.ROOT)).orElseThrow(()->new ResourceNotFoundException("User",auth.getName()));
        // Executive accounts have global read access to dashboards only. Their write and
        // finding workspace endpoints are blocked at the controller method level.
        boolean globalDashboardScope="ADMIN".equalsIgnoreCase(user.getRole())
                || "EXECUTIVE".equalsIgnoreCase(user.getRole());
        return new UserContext(user.getId(),user.getId().toString(),globalDashboardScope);
    }
    private String resolve(String sectionId) { String id=sections.resolve(sectionId).name(); if(!SECTIONS.contains(id)) throw new ValidationException("Unsupported report section: " + id); return id; }
    private String blankToNull(String value) { return value==null||value.isBlank()?null:value.trim(); }
    private Map<String,Long> aggregate(List<Object[]> rows) { Map<String,Long> values=new LinkedHashMap<>(); for(Object[] row:rows) values.put(row[0]==null?"UNSPECIFIED":row[0].toString(),((Number)row[1]).longValue()); return values; }
    private long number(Object value){return value==null?0:((Number)value).longValue();}
    private String textValue(Object value) {
        if(value==null) return null;
        if(value instanceof Clob clob) {
            try { return clob.getSubString(1,Math.toIntExact(clob.length())); }
            catch(SQLException|ArithmeticException e) { throw new IllegalStateException("Could not read comment preview text",e); }
        }
        return Objects.toString(value);
    }
    private Instant instantValue(Object value) {
        if(value==null) return null;
        if(value instanceof Instant instant) return instant;
        if(value instanceof Timestamp timestamp) return timestamp.toInstant();
        if(value instanceof OffsetDateTime dateTime) return dateTime.toInstant();
        if(value instanceof java.util.Date date) return date.toInstant();
        return Instant.parse(Objects.toString(value));
    }
    private static FindingRemediationAction newer(FindingRemediationAction previous,FindingRemediationAction next) {
        return previous.getCreatedAt().isAfter(next.getCreatedAt())?previous:next;
    }
    private void requireCommentsEnabled(String section) {
        if(!Set.of("gcp_va","internal_va","wiz_va","verizon_network_pt","verizon_gcp_pt").contains(section))
            throw new ValidationException("Comments are not enabled for this report section");
    }

    private Map<String,String> actorDisplayNames(Collection<String> actorIds) {
        Set<Long> ids=new HashSet<>();
        actorIds.stream().filter(Objects::nonNull).forEach(id->{try{ids.add(Long.parseLong(id));}catch(NumberFormatException ignored){}});
        Map<Long,AppUser> byId=new HashMap<>();
        if(!ids.isEmpty()) users.findAllById(ids).forEach(user->byId.put(user.getId(),user));
        Map<String,String> names=new HashMap<>();
        actorIds.stream().filter(Objects::nonNull).distinct().forEach(id->{
            try { AppUser user=byId.get(Long.parseLong(id)); names.put(id,user==null?id:(user.getFullName()==null||user.getFullName().isBlank()?user.getEmail():user.getFullName())); }
            catch(NumberFormatException ignored) { names.put(id,id); }
        });
        return names;
    }
    private void duration(String name,String section,String result,long started) { timer.recordDuration(name,section,result,java.time.Duration.ofNanos(Math.max(0,System.nanoTime()-started))); }
    public record UserContext(Long userId,String actorId,boolean admin) { }
    public record CommentIpSummary(long totalIps,long totalRecords) { }
}
