package com.company.vapt.finding.service;

import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.report.domain.ReportType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** A common publication cutoff for the overview and the presentation. Only fully committed
 * reports participate. A corrected upload supersedes a rolled-back publication. */
@Service
public class ExecutiveSnapshotService {
    private final NamedParameterJdbcTemplate jdbc;
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final List<String> ASSETS = List.of("SERVER","GCP","NETWORK","EUC");
    static final String UNKNOWN = "Unidentified";

    public ExecutiveSnapshotService(JdbcTemplate database) {
        JdbcTemplate reader = new JdbcTemplate(Objects.requireNonNull(database.getDataSource()));
        reader.setFetchSize(2000);
        this.jdbc = new NamedParameterJdbcTemplate(reader);
    }

    public record Batch(UUID id, LocalDate reportDate, Instant publishedAt) {}
    public record Overview(Instant asOf, LocalDate baseline, List<Section> sections, List<Owner> owners) {}
    public record Section(String id, String name, Batch batch, Batch baseline, Long baselineOpen, Long remaining,
                          Long open, Long closed, Long unanswered, Long missed, Long unidentified, Long missingOwner, Long missingCm5, Long missingCm6, Long missingApplication,
                          Map<String,Long> severity) {}
    public record Owner(String name, long open, long unanswered, long missed, long out, int reportsWithoutResponse) {}
    public record Snapshot(Overview overview, Map<ReportType,Report> reports) {
        String displayName(Owner owner) {
            return reports.values().stream().map(r->r.current.owners.get(owner.name()))
                    .filter(Objects::nonNull).map(stats->stats.displayName).filter(Objects::nonNull)
                    .min(String::compareTo).orElse("Name unavailable");
        }
    }
    private static final class OwnerStats {
        long open, unanswered, missed, out;
        int reports;
        String displayName;
        void remember(String candidate) {
            // Keep grouping by email. Resolve inconsistent spellings deterministically.
            if(candidate!=null && !UNKNOWN.equals(candidate) && (displayName==null || candidate.compareTo(displayName)<0))
                displayName=candidate;
        }
        Owner owner(String email) { return new Owner(displayName==null?email:displayName,open,unanswered,missed,out,reports); }
    }

    static final class Counts {
        long open, closed, unanswered, missed, unidentified, missingOwner, missingCm5, missingCm6, missingApplication;
        long out, within, remaining;
        final Map<String,Long> severity = new TreeMap<>(), status = new TreeMap<>();
        final Map<String,long[]> byEnvironment = new TreeMap<>(), bySeverity = new TreeMap<>();
        final Map<String,OwnerStats> owners = new HashMap<>();
        long unknownSla() { return open - out - within; }
        long unmappedUnanswered,unmappedMissed,unmappedOut;
        List<Owner> allOwners() { return owners.entrySet().stream().map(e->e.getValue().owner(e.getKey()))
                .sorted(Comparator.comparingLong(Owner::open).reversed().thenComparing(Owner::name)).toList(); }
        List<Owner> leaders() { return top(owners,false); }
        private void record(Row row, long count,long retained) {
            open+=count;
            remaining+=retained;
            if(row.noResponse) unanswered+=count;
            if(row.missed) missed+=count;
            if(row.owner.equals(UNKNOWN)) {
                missingOwner+=count;
                if(row.noResponse) unmappedUnanswered+=count;
                if(row.missed) unmappedMissed+=count;
                if(row.sla==1) unmappedOut+=count;
            }
            if(UNKNOWN.equals(row.cm5)) missingCm5+=count;
            if(UNKNOWN.equals(row.cm6)) missingCm6+=count;
            if(UNKNOWN.equals(row.application)) missingApplication+=count;
            if(row.hasGap()) unidentified+=count;
            if(row.sla == 0) within+=count;
            if(row.sla == 1) out+=count;
            byEnvironment.computeIfAbsent(row.environment,k->new long[3])[row.sla]+=count;
            bySeverity.computeIfAbsent(row.severity,k->new long[3])[row.sla]+=count;
            severity.merge(row.severity,count,Long::sum);
            status.merge(row.status,count,Long::sum);
            if(!row.owner.equals(UNKNOWN)) {
                OwnerStats owner = owners.computeIfAbsent(row.owner,k->new OwnerStats());
                owner.remember(row.displayName);
                owner.open+=count;
                if(row.noResponse) owner.unanswered+=count;
                if(row.missed) owner.missed+=count;
                if(row.sla==1) owner.out+=count;
            }
        }
    }
    record MappingGap(String application,String owner,String cm5,String cm6) {}
    static final class Report {
        final Map<MappingGap,Long> gaps = new TreeMap<>(Comparator.comparing(MappingGap::application)
                .thenComparing(MappingGap::owner).thenComparing(MappingGap::cm5).thenComparing(MappingGap::cm6));
        final ReportType type;
        final Batch batch, baseline;
        final Counts current = new Counts(), previous = new Counts();
        final Map<String,Counts> groups = new TreeMap<>(), priorGroups = new TreeMap<>();
        Report(ReportType type,Batch batch,Batch baseline) {
            this.type=type; this.batch=batch; this.baseline=baseline;
        }
        Section summary() {
            return new Section(type.getRouteSlug(),type.getDisplayName(),batch,baseline,
                    baseline==null?null:previous.open,baseline==null?null:current.remaining,
                    batch==null?null:current.open,batch==null?null:current.closed,
                    batch==null?null:current.unanswered,batch==null?null:current.missed,
                    batch==null?null:current.unidentified,batch==null?null:current.missingOwner,batch==null?null:current.missingCm5,
                    batch==null?null:current.missingCm6,batch==null?null:current.missingApplication,Map.copyOf(current.severity));
        }
    }

    private static List<Owner> top(Map<String,OwnerStats> owners,boolean gaps) {
        return owners.entrySet().stream().map(e->e.getValue().owner(e.getKey()))
                .filter(o -> !gaps || o.unanswered()>0 || o.missed()>0)
                .sorted(Comparator.comparingLong((Owner o)->gaps?o.unanswered():o.open()).reversed()
                        .thenComparing(Comparator.comparingLong(Owner::missed).reversed()).thenComparing(Owner::name))
                .limit(5).toList();
    }

    static void validate(LocalDate from,LocalDate to) {
        LocalDate today = LocalDate.now(IST);
        if(to!=null && to.isAfter(today)) throw new ValidationException("Snapshot date cannot be in the future.");
        if(from!=null && !from.isBefore(to==null?today:to))
            throw new ValidationException("The baseline must precede the snapshot date.");
    }
    private static Instant end(LocalDate day) { return day.plusDays(1).atStartOfDay(IST).toInstant().minusNanos(1000); }

    @PreAuthorize("hasAnyRole('ADMIN','EXECUTIVE')")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Snapshot read(LocalDate from, LocalDate to, ReportType only, ReportExportService.Filters filters, Instant pinned) {
        return build(from,to,only,filters,pinned,false);
    }

    @PreAuthorize("hasAnyRole('ADMIN','EXECUTIVE')")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Overview overview(LocalDate from, LocalDate to) {
        return build(from,to,null,null,null,true).overview();
    }

    private Snapshot build(LocalDate from, LocalDate to, ReportType only, ReportExportService.Filters filters,
                           Instant pinned, boolean summaryOnly) {
        validate(from,to);
        Instant now = Instant.now();
        Instant cutoff = to==null || to.equals(now.atZone(IST).toLocalDate()) ? now : end(to);
        if(pinned!=null) {
            if(pinned.isAfter(cutoff) || to!=null && !to.equals(pinned.atZone(IST).toLocalDate())
                    || from!=null && !pinned.isAfter(end(from)))
                throw new ValidationException("The snapshot cutoff does not match the comparison dates.");
            cutoff=pinned;
        }
        final Instant selectedCutoff=cutoff;
        boolean mappingsChanged = (pinned!=null || to!=null) && Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from cmdb_refresh where finished_at>:at or reversed_at>:at)",
                Map.of("at",Timestamp.from(cutoff)),Boolean.class));
        Map<ReportType,Report> reports = new EnumMap<>(ReportType.class);
        Map<String,OwnerStats> totals = new HashMap<>();
        for(ReportType type:ReportType.values()) {
            if(only!=null && only!=type) continue;
            List<Batch> history = jdbc.query("select id,report_date,completed_at from import_"+type.name()+
                    "_batch where status='COMMITTED' and completed_at is not null order by completed_at desc,id desc",
                    Map.of(),(r,n)->new Batch(r.getObject(1,UUID.class),
                            r.getObject(2,LocalDate.class),r.getTimestamp(3).toInstant()));
            List<Batch> published = history.stream().filter(b->!b.publishedAt().isAfter(selectedCutoff)).toList();
            Batch latest = published.isEmpty()?null:published.getFirst();
            Batch baseline = from==null ? (published.size()>1 ? published.get(1):null) :
                    published.stream().filter(b->!b.publishedAt().isAfter(end(from))).findFirst().orElse(null);
            Report report = new Report(type,latest,baseline);
            reports.put(type,report);
            if(latest==null) continue;
            Set<UUID> cohort = new HashSet<>();
            boolean historical=mappingsChanged || published.size()!=history.size();
            Instant base=baseline==null?null:(from==null?baseline.publishedAt():end(from));
            // Only the unfiltered latest overview needs baseline membership without prior dimensions.
            boolean fast=summaryOnly && !historical;
            if(!(fast && from==null && to==null && readPublished(report,cutoff))) {
                if(base!=null && !fast) scan(report,base,true,true,cohort,filters,null);
                scan(report,cutoff,false,historical,cohort,filters,fast?base:null);
            }
            report.current.owners.forEach((key,value)->{
                OwnerStats total = totals.computeIfAbsent(key,k->new OwnerStats());
                // Keep overview identities stable. Only the deck resolves them to names.
                total.open+=value.open;
                total.unanswered+=value.unanswered;
                total.missed+=value.missed;
                total.out+=value.out;
                if(value.unanswered>0) total.reports++;
            });
        }
        Overview overview=new Overview(cutoff,from,reports.values().stream().map(Report::summary).toList(),top(totals,true));
        return new Snapshot(overview,reports);
    }

    private static String clean(String value) {
        if(value==null || value.isBlank() || Set.of("unidentified","unknown","n/a","null","-","unmapped").contains(value.trim().toLowerCase(Locale.ROOT))) return UNKNOWN;
        return value.trim();
    }

    private static String person(String value) {
        String name=clean(value);
        return name.chars().anyMatch(Character::isLetter) ? name : UNKNOWN;
    }
    private static String ownerName(String value) {
        String name=person(value);
        return name.contains("@") ? UNKNOWN : name;
    }

    private record Row(String owner, String displayName, String cm5, String cm6, String application,
                       String severity, String environment, String group, String status, boolean noResponse,
                       boolean missed, int sla) {
        boolean hasGap() {
            return UNKNOWN.equals(owner)||UNKNOWN.equals(cm5)||UNKNOWN.equals(cm6)||UNKNOWN.equals(application);
        }
        MappingGap gap() {
            String label=UNKNOWN.equals(displayName) ? (UNKNOWN.equals(owner)?UNKNOWN:"Name unavailable") : displayName;
            if(UNKNOWN.equals(owner) && !UNKNOWN.equals(displayName)) label+=" (email missing)";
            return new MappingGap(application,label,cm5,cm6);
        }
    }
    private static String responseStatus(String action,boolean missed) {
        return switch(action==null?"":action) {
            case "FALSE_POSITIVE_RAISED" -> "FP requested";
            case "FALSE_POSITIVE_APPROVED" -> "FP approved";
            case "REMEDIATED","ALREADY_REMEDIATED" -> "In validation";
            case "REMEDIATION_DATE" -> missed?"Date missed":"Date given";
            default -> "No response";
        };
    }

    private static Row row(ResultSet r,LocalDate date,Instant at,ReportType type) throws SQLException {
        String owner = clean(r.getString("owner_email"));
        if(!owner.contains("@")) owner=UNKNOWN;
        else owner=owner.toLowerCase(Locale.ROOT);
        String severity = clean(r.getString("severity"));
        if(UNKNOWN.equals(severity)) severity=clean(r.getString("risk_rating"));
        String asset=clean(r.getString("asset")).toUpperCase(Locale.ROOT);
        if(asset.equals("GCP/CLOUD")) asset="GCP";
        String group=ASSETS.contains(asset)?asset:UNKNOWN;
        String action=r.getString("action_type");
        LocalDate promised=r.getObject("selected_date",LocalDate.class);
        boolean missed=promised!=null && promised.isBefore(date);
        String status=responseStatus(action,missed);
        String dueAt=r.getString("sla_due_at");
        int sla=switch(clean(r.getString("compliance_status")).toUpperCase(Locale.ROOT)) {
            case "WITHIN SLA","WIS" -> 0;
            case "OUT OF SLA","OOS","OUTSIDE SLA" -> 1;
            default -> 2;
        };
        if(sla==2 && dueAt!=null) {
            try { sla=OffsetDateTime.parse(dueAt.replace(' ','T').replaceFirst("([+-][0-9]{2})$","$1:00")).toInstant().isBefore(at)?1:0; }
            catch(DateTimeException ignored) { /* Never guess an offset for a legacy timestamp. */ }
        }
        String name=ownerName(r.getString(type==ReportType.appsec_findings_pt?"primary_owner":"owned_by"));
        if(UNKNOWN.equals(name) && type==ReportType.appsec_findings_pt) name=ownerName(r.getString("owned_by"));
        return new Row(owner,name,person(r.getString("cm5")),person(r.getString("cm6")),
                clean(r.getString("application_name")),severity,clean(r.getString("environment")),
                group,status,"No response".equals(status),missed,sla);
    }

    private static final List<String> DIMENSIONS=List.of("owner_email","owned_by","primary_owner","cm5","cm6","application_name","environment",
            "asset","sla_due_at","compliance_status","severity","risk_rating");

    private void scan(Report report,Instant at,boolean prior,boolean historical,Set<UUID> cohort,ReportExportService.Filters filters,Instant base) {
        String s=report.type.name();
        LocalDate day=at.atZone(IST).toLocalDate();
        MapSqlParameterSource params=new MapSqlParameterSource("at",Timestamp.from(at));
        List<String> fields=new ArrayList<>(DIMENSIONS);
        List<String> terms=new ArrayList<>();
        if(filters!=null) {
            filter(fields,terms,params,"application_name",filters.application());
            filter(fields,terms,params,"ip_address",filters.ipAddress());
            filter(fields,terms,params,report.type==ReportType.appsec_findings_pt?"record_id":"app_tag",filters.appTag());
            filter(fields,terms,params,"risk_rating",filters.riskRating());
            filter(fields,terms,params,"severity",filters.severity());
            filter(fields,terms,params,"compliance_status",filters.compliance());
            filter(fields,terms,params,"environment",filters.environment());
            if(filters.query()!=null && !filters.query().isBlank()) {
                fields.add("source_values");
                fields.add("display_name");
                String identity=report.type.getIdentityColumn();
                if(!fields.contains(identity)) fields.add(identity);
                params.addValue("query","%"+filters.query().trim()+"%");
                terms.add("(display_name ilike :query or source_values ilike :query or "+identity+" ilike :query)");
            }
        }
        String selected=terms.isEmpty()?"true":"coalesce("+String.join(" and ",terms)+",false)";
        StringJoiner projection=new StringJoiner(",");
        for(String field:fields) projection.add(historical?
                "case when jsonb_exists(h.fields,'"+field+"') then h.fields->>'"+field+"' else f."+field+"::text end as "+field:
                "f."+field);
        // First later change carries the value in force at the cutoff, including an explicit NULL.
        String changes=historical?"""
            left join (
              select finding_id,jsonb_object_agg(field_name,old_value) fields from (
                select distinct on(c.finding_id,c.field_name) c.finding_id,c.field_name,c.old_value
                from (
                  select f.finding_id,f.field_name,f.old_value,b.completed_at changed_at
                  from %1$s_finding_change_all f join import_%1$s_batch b on b.id=f.batch_id
                  where b.status='COMMITTED' and b.completed_at>:at and f.field_name in ('%2$s')
                  union all
                  select finding_id,field_name,old_value,changed_at from cmdb_mapping_change
                  where section='%1$s' and changed_at>:at and field_name in ('%2$s')
                ) c
                order by c.finding_id,c.field_name,c.changed_at
              ) first_change group by finding_id
            ) h on h.finding_id=f.id
            """.formatted(s,String.join("','",fields)):"";
        // Only the prior state needs to undo later lifecycle changes. An absent report row
        // alone is insufficient evidence of closure when an identity was ambiguous.
        if(base!=null) params.addValue("base",Timestamp.from(base));
        String lifecycle=historical || base!=null?"""
            left join (
              select distinct on(e.finding_id) e.finding_id,e.event_type
              from %1$s_reconciliation_all e join import_%1$s_batch b on b.id=e.batch_id
              where b.status='COMMITTED' and b.completed_at>:at and e.event_type in ('CLOSED','REOPENED')
              order by e.finding_id,b.completed_at,e.occurred_at
            ) next_event on next_event.finding_id=f.id
            """.formatted(s):"";
        if(base!=null) lifecycle=lifecycle.replace(":at",":base");
        String open=historical?"coalesce(next_event.event_type='CLOSED',f.lifecycle_state='OPEN')":"f.lifecycle_state='OPEN'";
        String actions=prior?"null::text action_type,null::date selected_date":"a.action_type,a.selected_date";
        String actionJoin=prior?"":"left "+latestActions(s);
        String baselineMember=base==null?"false":
                "b.completed_at<=:base and coalesce(next_event.event_type='CLOSED',f.lifecycle_state='OPEN')";
        String sql="""
            select %1$s matches, id, is_open, baseline_member, %2$s, action_type, selected_date from (
                select f.id,(%10$s) as baseline_member,%3$s as is_open,%4$s,%5$s
                from %6$s_finding f join import_%6$s_batch b on b.id=f.first_seen_batch_id
                %7$s %8$s %9$s
                where b.status='COMMITTED' and b.completed_at<=:at and f.lifecycle_state<>'WITHDRAWN'
            ) snapshot
            """.formatted(selected,String.join(",",DIMENSIONS),open,projection,actions,s,changes,lifecycle,actionJoin,baselineMember);
        // Send one row per distinct breakdown. Only two-date comparisons need membership IDs.
        boolean needIds=prior || !cohort.isEmpty();
        String axes="matches,is_open,"+String.join(",",DIMENSIONS)+",action_type,selected_date";
        String grouped="select "+axes+",count(*) as weight,count(*) filter(where baseline_member) as prior_open"+(needIds?",array_agg(id) as ids":"")
                +" from ("+sql+") details group by "+axes;
        Counts total=prior?report.previous:report.current;
        jdbc.query(grouped,params,(RowCallbackHandler) rs->{
            boolean matches=rs.getBoolean("matches");
            long count=rs.getLong("weight");
            long retained=rs.getLong("prior_open");
            report.previous.open+=retained;
            if(!rs.getBoolean("is_open")) {
                if(matches) total.closed+=count;
                return;
            }

            if(needIds){
                java.sql.Array values=rs.getArray("ids");
                try {
                    for(UUID id:(UUID[])values.getArray()) {
                        if(prior && matches) cohort.add(id);
                        if(!prior && cohort.contains(id)) retained++;
                    }
                } finally { values.free(); }
            }
            if(!matches) {
                total.remaining+=retained;
                return;
            }
            Row row=row(rs,day,at,report.type);
            if (!prior && row.hasGap()) report.gaps.merge(row.gap(),count,Long::sum);
            total.record(row,count,retained);
            if(report.type==ReportType.internal_va)
                (prior?report.priorGroups:report.groups).computeIfAbsent(row.group,k->new Counts()).record(row,count,retained);
        });
    }

    private static String latestActions(String s) {
        return """
            join (
              select distinct on(a.finding_id) a.finding_id,a.action_type,a.selected_date
              from %1$s_remediation_action a
              left join (
                select e.finding_id,max(e.occurred_at) reopened
                from %1$s_reconciliation_all e join import_%1$s_batch b on b.id=e.batch_id
                where b.status='COMMITTED' and b.completed_at<=:at and e.event_type='REOPENED'
                group by e.finding_id
              ) re on re.finding_id=a.finding_id
              where a.created_at<=:at and (re.reopened is null or a.created_at>=re.reopened)
              order by a.finding_id,a.created_at desc,a.id desc
            ) a on a.finding_id=f.id
            """.formatted(s);
    }

    // The default overview uses published counts. Resolve SLA against the request clock
    // and apply current actions separately, so neither midnight nor a response needs a refresh.
    private boolean readPublished(Report report, Instant at) {
        String s=report.type.name();
        LocalDate day=at.atZone(IST).toLocalDate();
        MapSqlParameterSource params=new MapSqlParameterSource("at",Timestamp.from(at));
        Counts totals=report.current;
        String sql="""
            select *,null::text as environment,null::text as asset,null::text as primary_owner,null::text as owned_by,
                   null::text as action_type,null::date as selected_date
            from %s_overview_totals where published
            """.formatted(s);
        jdbc.query(sql,params,(RowCallbackHandler) r->{
            long weight=r.getLong("weight"), baseline=r.getLong("prior_open");
            report.previous.open+=baseline;
            if("OPEN".equals(r.getString("lifecycle_state"))) totals.record(row(r,day,at,report.type),weight,baseline);
            else totals.closed+=weight;
        });
        if(totals.open+totals.closed==0) return false;
        String changes="""
            select f.owner_email,a.action_type,a.selected_date,count(*) as weight
            from %1$s_finding f join import_%1$s_batch b on b.id=f.first_seen_batch_id
            %2$s
            where b.status='COMMITTED' and b.completed_at<=:at and f.lifecycle_state='OPEN'
            group by f.owner_email,a.action_type,a.selected_date
            """.formatted(s,latestActions(s));
        jdbc.query(changes,params,(RowCallbackHandler) r->{
            long weight=r.getLong("weight");
            OwnerStats owner=totals.owners.get(clean(r.getString("owner_email")).toLowerCase(Locale.ROOT));
            LocalDate promised=r.getObject("selected_date",LocalDate.class);
            boolean missed=promised!=null && promised.isBefore(day);
            if(missed) {
                totals.missed+=weight;
                if(owner!=null) owner.missed+=weight;
            }
            if(!"No response".equals(responseStatus(r.getString("action_type"),missed))) {
                totals.unanswered-=weight;
                if(owner!=null) owner.unanswered-=weight;
            }
        });
        return true;
    }

    private static void filter(List<String> fields,List<String> terms,MapSqlParameterSource params,String column,String value) {
        if(value==null || value.isBlank()) return;
        if(!fields.contains(column)) fields.add(column);
        terms.add("lower("+column+")=lower(:"+column+")");
        params.addValue(column,value.trim());
    }
}
