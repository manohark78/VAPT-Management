package com.company.vapt.finding.service;

import com.company.vapt.finding.dto.response.FindingCommentDto;
import com.company.vapt.finding.dto.response.FindingHistoryItemDto;
import com.company.vapt.finding.dto.response.FindingRcaDto;
import com.company.vapt.finding.entity.*;
import com.company.vapt.finding.repository.FindingCommentRepository;
import com.company.vapt.finding.repository.FindingEventRepository;
import com.company.vapt.finding.repository.FindingRcaRepository;
import com.company.vapt.finding.repository.FindingRemediationActionRepository;
import com.company.vapt.finding.repository.FindingRepository;
import com.company.vapt.report.entity.ReportSection;
import com.company.vapt.report.repository.ReportSectionRepository;
import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.response.PageResponse;
import com.company.vapt.common.exception.ResourceNotFoundException;
import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.common.exception.ConflictException;
import com.company.vapt.finding.dto.response.*;
import com.company.vapt.finding.repository.*;
import com.company.vapt.user.service.UserScopeService;
import com.company.vapt.user.domain.AppUser;
import com.company.vapt.user.repository.AppUserRepository;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@Service
public class FindingWorkflowService {
    private final FindingWorkspaceService workspace;
    private final FindingRepository findings;
    private final ReportFindingRepository reportFindings;
    private final FindingEventRepository events;
    private final FindingCommentRepository comments;
    private final FindingCommentRevisionRepository commentRevisions;
    private final FindingRemediationActionRepository actions;
    private final FindingRcaRepository rcas;
    private final ReportSectionRepository sections;
    private final UserScopeService scopes;
    private final AuditService audit;
    private final AppUserRepository appUsers;
    private final ImportBatchRepository batches;
    private final FindingReadRepository reads;
    private final com.company.vapt.report.domain.ReportSectionRegistry registry;
    private final com.company.vapt.report.repository.ReportSectionLockRepository locks;

    public FindingWorkflowService(FindingWorkspaceService workspace, FindingRepository findings, ReportFindingRepository reportFindings,
                                  FindingEventRepository events, FindingCommentRepository comments, FindingCommentRevisionRepository commentRevisions,
                                  FindingRemediationActionRepository actions, FindingRcaRepository rcas, ReportSectionRepository sections,
                                  UserScopeService scopes, AuditService audit, AppUserRepository appUsers, ImportBatchRepository batches,
                                  FindingReadRepository reads, com.company.vapt.report.domain.ReportSectionRegistry registry,
                                  com.company.vapt.report.repository.ReportSectionLockRepository locks) {
        this.reads=reads; this.registry=registry; this.locks=locks;
        this.workspace = workspace;
        this.findings = findings;
        this.reportFindings = reportFindings;
        this.events = events;
        this.comments = comments;
        this.commentRevisions = commentRevisions;
        this.actions = actions;
        this.rcas = rcas;
        this.sections = sections;
        this.scopes = scopes;
        this.audit = audit;
        this.appUsers = appUsers;
        this.batches = batches;
    }

    @Transactional(readOnly = true)
    public PageResponse<FindingCommentDto> comments(String sectionId, String ip, String application, String tag, Authentication auth, int page, int size) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        sectionId=registry.resolve(sectionId).name();
        if ("appsec_findings_pt".equals(sectionId)) throw new ValidationException("Use record comments for AppSec");
        validateContext(sectionId, ip, application, tag, actor);
        ensureNoImportInProgress(sectionId);
        Page<FindingComment> commentPage = comments.findCurrentAuthorizedFiltered(sectionId, actor.admin(), actor.userId(), ip,
                application, tag, PageRequest.of(Math.max(0, page), Math.max(1, Math.min(100, size)), Sort.by("createdAt").descending()));
        Map<String, String> names = actorDisplayNames(commentPage.getContent().stream().map(FindingComment::getActorUserId).toList());
        return PageResponse.from(commentPage.map(c -> commentDto(c, names, actor)));
    }

    @Transactional(readOnly = true)
    public PageResponse<FindingCommentDto> commentsForFinding(UUID findingId, Authentication auth, int page, int size) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        Finding finding = authorizedFinding(findingId, actor);
        Page<FindingComment> commentPage = comments.findByFindingIdAndDeletedFalseOrderByCreatedAtDesc(findingId,
                PageRequest.of(Math.max(0, page), Math.max(1, Math.min(100, size)), Sort.by("createdAt").descending()));
        Map<String, String> names = actorDisplayNames(commentPage.getContent().stream().map(FindingComment::getActorUserId).toList());
        return PageResponse.from(commentPage.map(c -> commentDto(c, names, actor)));
    }

    private enum Remediation {
        FALSE_POSITIVE_RAISED, FALSE_POSITIVE_APPROVED, REMEDIATION_DATE, REMEDIATED;

        static String validate(String action, LocalDate date, String note, boolean admin) {
            if (action==null || action.isBlank() || note==null || note.isBlank() || note.length()>10000)
                throw new ValidationException("Choose a remediation action and enter a comment of 1 to 10000 characters.");
            Remediation kind;
            try { kind=valueOf(action); }
            catch (IllegalArgumentException invalid) { throw new ValidationException("Unknown remediation action"); }
            if (kind==FALSE_POSITIVE_APPROVED && !admin)
                throw new org.springframework.security.access.AccessDeniedException("Administrator approval is required");
            if ((kind==REMEDIATION_DATE)!=(date!=null))
                throw new ValidationException("Choose a date only for the Remediation Date action");
            if (date!=null && date.isBefore(com.company.vapt.common.time.TimezoneUtils.currentDate()))
                throw new ValidationException("Remediation date cannot be in the past.");
            return kind==REMEDIATED ? "ALREADY_REMEDIATED" : kind.name();
        }
    }

    // Only called with the locked, authorized finding in the remediation transaction.
    private void recordComment(Finding finding,String note,UUID key,FindingWorkspaceService.UserContext actor) {
        var section=finding.getReportSection();
        boolean appSec="appsec_findings_pt".equals(section.getId());
        Instant now=Instant.now();
        var comment=new FindingComment(UUID.randomUUID(),section,finding,
                appSec?"AppSec":Objects.toString(finding.getIpAddress(),""),
                appSec?"AppSec":Objects.toString(finding.getApplicationName(),""),
                Objects.toString(appSec?finding.getSourceUid():finding.getAppTag(),""),
                note.strip(),actor.actorId(),now,key);
        if(!comments.insertIdempotently(comment).inserted())
            throw new ConflictException("COMMENT_KEY_USED","This comment key was already used. Reload the finding.");
        commentRevisions.save(new FindingCommentRevision(UUID.randomUUID(),comment,1,"CREATED",note.strip(),actor.actorId(),now));
        audit.recordInWorkflowTransaction(actor.actorId(),actor.admin()?"ADMIN":"USER","FINDING_COMMENT_CREATED",
                "FINDING_COMMENT",comment.getId().toString(),"section="+section.getId()+";findingId="+finding.getId());
    }

    @Transactional
    public FindingCommentDto editComment(UUID commentId, String text, long expectedVersion, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        if (text == null || text.isBlank() || text.length() > 10000)
            throw new ValidationException("Comment must contain 1 to 10000 characters");
        FindingComment comment = comments.findById(commentId).orElseThrow(() -> new ResourceNotFoundException("Comment", commentId.toString()));
        if (comment.getFinding() == null)
            throw new ValidationException("Legacy group comments cannot be edited as finding comments");
        ensureNoImportInProgress(comment.getReportSection().getId());
        if (!actor.actorId().equals(comment.getActorUserId()))
            throw new org.springframework.security.access.AccessDeniedException("Only the comment author can edit this comment");
        authorizedFinding(comment.getFinding().getId(), actor);
        if (comment.isDeleted()) throw new ConflictException("COMMENT_DELETED", "This comment was deleted. Reload the comments.");
        if (comment.getVersion() != expectedVersion)
            throw new ConflictException("COMMENT_VERSION_CONFLICT", "This comment changed. Reload it before saving.");
        Instant now = Instant.now();
        String updatedText = text.trim();
        comment.updateText(updatedText, now);
        if (!comments.updateTextIfVersion(comment, expectedVersion, java.sql.Timestamp.from(now)))
            throw new ConflictException("COMMENT_VERSION_CONFLICT", "This comment changed. Reload it before saving.");
        commentRevisions.save(new FindingCommentRevision(UUID.randomUUID(), comment, (int) commentRevisions.countByCommentId(commentId) + 1, "EDITED", updatedText, actor.actorId(), now));
        audit.recordInWorkflowTransaction(actor.actorId(), actor.admin() ? "ADMIN" : "USER", "FINDING_COMMENT_EDITED", "FINDING_COMMENT", commentId.toString(), "findingId=" + comment.getFinding().getId());
        return FindingCommentDto.from(comment, actorDisplayName(comment.getActorUserId()), actor.actorId(), actor.admin());
    }

    @Transactional
    public void deleteComment(UUID commentId, long expectedVersion, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        FindingComment comment = comments.findById(commentId).orElseThrow(() -> new ResourceNotFoundException("Comment", commentId.toString()));
        if (comment.getFinding() == null)
            throw new ValidationException("Legacy group comments cannot be deleted through the finding workflow");
        ensureNoImportInProgress(comment.getReportSection().getId());
        if (!actor.admin() && !actor.actorId().equals(comment.getActorUserId()))
            throw new org.springframework.security.access.AccessDeniedException("Only the comment author or an administrator can delete this comment");
        authorizedFinding(comment.getFinding().getId(), actor);
        if (comment.isDeleted()) throw new ConflictException("COMMENT_DELETED", "This comment was already deleted. Reload the comments.");
        if (comment.getVersion() != expectedVersion)
            throw new ConflictException("COMMENT_VERSION_CONFLICT", "This comment changed. Reload it before deleting.");
        if (!comment.isDeleted()) {
            Instant now = Instant.now();
            commentRevisions.save(new FindingCommentRevision(UUID.randomUUID(), comment, (int) commentRevisions.countByCommentId(commentId) + 1, "DELETED", comment.getCommentText(), actor.actorId(), now));
            if (!comments.softDeleteIfVersion(comment, expectedVersion, java.sql.Timestamp.from(now)))
                throw new ConflictException("COMMENT_VERSION_CONFLICT", "This comment changed. Reload it before deleting.");
            comment.softDelete(now);
            audit.recordInWorkflowTransaction(actor.actorId(), actor.admin() ? "ADMIN" : "USER", "FINDING_COMMENT_DELETED", "FINDING_COMMENT", commentId.toString(), "findingId=" + comment.getFinding().getId());
        }
    }

    private FindingCommentDto commentDto(FindingComment comment, Map<String, String> names, FindingWorkspaceService.UserContext actor) {
        return FindingCommentDto.from(comment, names.get(comment.getActorUserId()), actor.actorId(), actor.admin());
    }

    private void ensureNoImportInProgress(String sectionId) {
        locks.lockShared(sectionId);
        if (batches.findInProgressBatch(sectionId).isPresent())
            throw new ConflictException("IMPORT_IN_PROGRESS", "Changes are paused while this report import is processing. Try again after it completes.");
    }

    @Transactional(readOnly = true)
    public List<FindingCommentRevisionDto> commentHistory(UUID commentId, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        FindingComment comment = comments.findById(commentId).orElseThrow(() -> new ResourceNotFoundException("Comment", commentId.toString()));
        if (comment.getFinding() == null)
            throw new ValidationException("Legacy group comments do not have finding-level revision history");
        authorizedFinding(comment.getFinding().getId(), actor);
        List<FindingCommentRevision> revisions = commentRevisions.findByCommentIdOrderByRevisionNumberAsc(commentId);
        Map<String, String> names = actorDisplayNames(revisions.stream().map(FindingCommentRevision::getActorUserId).toList());
        return revisions.stream().map(r -> FindingCommentRevisionDto.from(r, names.get(r.getActorUserId()))).toList();
    }

    private Map<String, String> actorDisplayNames(Collection<String> actorIds) {
        List<Long> ids = actorIds.stream().filter(Objects::nonNull).map(id -> {
                    try {
                        return Long.valueOf(id);
                    } catch (NumberFormatException ignored) {
                        return null;
                    }
                })
                .filter(Objects::nonNull).distinct().toList();
        Map<Long, AppUser> users = new HashMap<>();
        if (!ids.isEmpty()) appUsers.findAllById(ids).forEach(user -> users.put(user.getId(), user));
        Map<String, String> names = new HashMap<>();
        actorIds.stream().filter(Objects::nonNull).distinct().forEach(id -> {
            try {
                AppUser user = users.get(Long.parseLong(id));
                names.put(id, user == null ? id : (user.getFullName() == null || user.getFullName().isBlank() ? user.getEmail() : user.getFullName()));
            } catch (NumberFormatException ignored) {
                names.put(id, id);
            }
        });
        return names;
    }

    private String actorDisplayName(String actorUserId) {
        return actorDisplayNames(List.of(actorUserId)).get(actorUserId);
    }

    @Transactional
    public UUID currentRemediationVersion(UUID findingId, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        Finding finding = authorizedFinding(findingId, actor);
        return actions.findByFindingIdOrderByCreatedAtDesc(finding.getId()).stream().findFirst()
                .map(FindingRemediationAction::getId).orElse(null);
    }

    @Transactional
    public FindingRemediationAction updateRemediation(UUID findingId, String action, LocalDate date, UUID expectedActionId, String note, UUID noteKey, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        Finding finding = authorizedFinding(findingId, actor);
        ReportType reportType = ReportType.valueOf(finding.getReportSection().getId());
        ensureNoImportInProgress(reportType.name());
        if (!reportFindings.lockFinding(reportType, findingId))
            throw new ResourceNotFoundException("Finding", findingId.toString());
        UUID currentActionId = actions.findByFindingIdOrderByCreatedAtDesc(findingId).stream().findFirst()
                .map(FindingRemediationAction::getId).orElse(null);
        if (!Objects.equals(currentActionId, expectedActionId))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                    "Remediation changed since this editor was opened. Reload the finding and apply the update again.");
        String storedAction=Remediation.validate(action,date,note,actor.admin());
        if(!"OPEN".equals(finding.getLifecycleState())) throw new ValidationException("Only open findings can be updated.");
        recordComment(finding,note,noteKey==null?UUID.randomUUID():noteKey,actor);
        FindingRemediationAction saved = actions.save(new FindingRemediationAction(UUID.randomUUID(), finding, storedAction, date, actor.actorId(), Instant.now()));
        audit.recordInWorkflowTransaction(actor.actorId(), actor.admin() ? "ADMIN" : "USER", "FINDING_REMEDIATION_UPDATED", "FINDING", findingId.toString(), "action=" + action + ";selectedDate=" + (date == null ? "" : date));
        return saved;
    }

    public record BulkFilter(@jakarta.validation.constraints.NotBlank String ip,
            @jakarta.validation.constraints.NotBlank String application,@jakarta.validation.constraints.NotBlank String appTag,
            String riskRating,String severity,String compliance,String environment,String query) {}
    public record BulkPreview(int count,UUID revision) {}

    private FindingReadRepository.Selection select(String section, BulkFilter filter, FindingWorkspaceService.UserContext actor,boolean lock) {
        ReportType type=registry.resolve(section);
        if(type==ReportType.appsec_findings_pt) throw new ValidationException("Bulk action unavailable for AppSec");
        return reads.selection(type,actor.admin(),actor.userId(),filter.ip(),filter.application(),filter.appTag(),filter.riskRating(),
                filter.severity(),filter.compliance(),filter.environment(),filter.query(),lock);
    }

    @Transactional(readOnly=true)
    public BulkPreview preview(String section,BulkFilter filter,Authentication auth) {
        var selection=select(section,filter,workspace.context(auth),false);
        return new BulkPreview(selection.ids().size(),selection.revision());
    }

    @Transactional
    public int bulkUpdateRemediationForGroup(String section, BulkFilter filter, UUID revision,
            String action, LocalDate date, String comment, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        ReportType type=registry.resolve(section);
        String sectionId=type.name();
        ensureNoImportInProgress(sectionId);
        var selection=select(sectionId,filter,actor,true);
        List<UUID> ids=selection.ids();
        if (ids.isEmpty() || !selection.revision().equals(revision))
            throw new ConflictException("GROUP_CHANGED","Findings changed. Refresh the selection and confirm again.");

        String storedAction=Remediation.validate(action,date,comment,actor.admin());

        List<Finding> group = new java.util.ArrayList<>(ids.size());
        for (int start = 0; start < ids.size(); start += 1000) {
            group.addAll(findings.findByIdIn(ids.subList(start, Math.min(start + 1000, ids.size()))));
        }
        Set<UUID> resolvedIds = new HashSet<>();
        group.forEach(f -> resolvedIds.add(f.getId()));
        if (resolvedIds.size() != ids.size()) throw new IllegalStateException("Remediation group changed during update");
        if (!"REMEDIATION_DATE".equals(action)) {
            Map<UUID, String> current = actions.findCurrentStatusTypes(type, ids);
            Set<String> states = new HashSet<>();
            ids.forEach(id -> states.add(current.getOrDefault(id, "<EMPTY>")));
            if (states.size() > 1)
                throw new ValidationException("INCONSISTENT_REMEDIATION_STATE: These findings have different remediation states. Apply dates with comments in bulk, or update statuses individually.");
        }

        Instant now = Instant.now();
        String details = "action=" + action + ";selectedDate=" + (date == null ? "" : date) + ";groupCount=" + ids.size();
        List<FindingRemediationAction> newActions = new ArrayList<>(group.size());
        for (Finding finding : group) {
            newActions.add(new FindingRemediationAction(UUID.randomUUID(),finding,storedAction,date,actor.actorId(),now));
            audit.recordInWorkflowTransaction(actor.actorId(),actor.admin()?"ADMIN":"USER",
                    "FINDING_REMEDIATION_UPDATED","FINDING",finding.getId().toString(),details);
            recordComment(finding,comment,UUID.randomUUID(),actor);
        }
        actions.saveAll(type,newActions);
        return group.size();
    }

    @Transactional(readOnly = true)
    public List<FindingHistoryItemDto> history(UUID findingId, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        Finding finding = authorizedFinding(findingId, actor);
        List<FindingHistoryItemDto> items = new ArrayList<>();
        for (FindingEvent e : events.findByFindingIdOrderByOccurredAtAsc(findingId))
            items.add(new FindingHistoryItemDto("LIFECYCLE", e.getEventType(), e.getActorUserId(), e.getDetails(), null, e.getOccurredAt(), null));
        for (FindingRemediationAction a : actions.findByFindingIdOrderByCreatedAtDesc(findingId))
            items.add(new FindingHistoryItemDto("REMEDIATION", FindingRemediationAction.apiActionType(a.getActionType()), a.getActorUserId(), a.getSelectedDate() == null ? null : "selectedDate=" + a.getSelectedDate(), null, a.getCreatedAt(), null, null));
        for (FindingRca r : rcas.findByFindingIdOrderBySubmittedAtDesc(findingId)) {
            String event = "Reopened " + com.company.vapt.common.time.TimezoneUtils.convertUtcToIst(r.getReopenEvent().getOccurredAt());
            items.add(new FindingHistoryItemDto("RCA", "SUBMITTED", r.getSubmittedByUserId(), event + " · " + r.getNarrative(), r.getId(), r.getSubmittedAt(), r.getStatus()));
            if (r.getReviewedAt() != null)
                items.add(new FindingHistoryItemDto("RCA", r.getStatus(), r.getReviewedByUserId(), event + (blank(r.getReviewNote()) ? "" : " · " + r.getReviewNote()), r.getId(), r.getReviewedAt(), r.getStatus()));
        }
        items.addAll(reportFindings.mappingHistory(finding.getReportSection().getId(),findingId));
        items.sort(Comparator.comparing(FindingHistoryItemDto::at));
        Map<String, String> actorNames = actorDisplayNames(items.stream().map(FindingHistoryItemDto::actorUserId).filter(Objects::nonNull).toList());
        return items.stream().map(item -> new FindingHistoryItemDto(item.kind(), item.action(), item.actorUserId(), item.detail(), item.referenceId(), item.at(), item.status(), actorNames.get(item.actorUserId()))).toList();
    }

    @Transactional(readOnly=true)
    public List<FindingReadRepository.CoverageFinding> coverageFindings(String section, Authentication auth,
            FindingReadRepository.CoverageQuery query, String email, String owner, String app, String metric, int page) {
        var actor = workspace.context(auth);
        return reads.coverageFindings(registry.resolve(section), actor.admin(), actor.userId(), query, email, owner, app, metric, page);
    }

    @Transactional(readOnly=true)
    public List<FindingRcaRepository.RcaTask> rcaQueue(String section, Authentication auth, int page, boolean reviewOnly) {
        var actor = workspace.context(auth);
        return rcas.outstanding(registry.resolve(section), actor.admin(), actor.userId(), page, reviewOnly);
    }

    @Transactional
    public FindingRcaDto submitRca(UUID findingId, UUID reopenEventId, String cause, String correction,
                                  String prevention, LocalDate targetDate, Authentication auth) {
        if (reopenEventId == null || blank(cause) || blank(correction) || blank(prevention) || targetDate == null)
            throw new ValidationException("Supply the reopen event, cause, corrective action, prevention and target date");
        if (targetDate.isBefore(com.company.vapt.common.time.TimezoneUtils.currentDate()))
            throw new ValidationException("RCA target date cannot be in the past.");
        String narrative = "Root cause: " + cause.strip() + "\nCorrective action: " + correction.strip()
                + "\nPrevention: " + prevention.strip() + "\nTarget date: " + targetDate;

        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        Finding finding = authorizedFinding(findingId, actor);
        ReportType reportType = ReportType.valueOf(finding.getReportSection().getId());
        ensureNoImportInProgress(reportType.name());
        var routing = rcas.reviewer(reportType, findingId, actor.userId(), reopenEventId)
                .orElseThrow(() -> new ResourceNotFoundException("Reopen event", reopenEventId.toString()));
        if (narrative.length() > 10000)
            throw new ValidationException("RCA exceeds the supported length");
        FindingEvent reopen = events.findByFindingIdAndEventTypeOrderByOccurredAtDesc(findingId, "REOPENED")
                .stream().filter(event -> reopenEventId.equals(event.getId())).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Reopen event", reopenEventId.toString()));
        List<FindingRca> prior = rcas.findByFindingIdOrderBySubmittedAtDesc(findingId).stream().filter(r -> r.getReopenEvent().getId().equals(reopen.getId())).toList();
        if (!prior.isEmpty() && Set.of("PENDING", "APPROVED").contains(prior.getFirst().getStatus()))
            throw new ValidationException("RCA has already been submitted for this reopen event");
        FindingRca saved = rcas.save(new FindingRca(UUID.randomUUID(), finding, reopen, narrative, actor.actorId(), Instant.now()));
        events.save(new FindingEvent(UUID.randomUUID(), finding, reopen.getImportBatch(), reopen.getSourceRecord(), "RCA_SUBMITTED", Instant.now(), actor.actorId(), "RCA submitted"));
        audit.recordInWorkflowTransaction(actor.actorId(), actor.admin() ? "ADMIN" : "USER", "FINDING_RCA_SUBMITTED", "FINDING", findingId.toString(), "rcaId=" + saved.getId() + ";reopen=" + reopenEventId + ";cm5=" + routing.cm5());
        rcas.notifyReviewer(reportType,saved.getId());
        return FindingRcaDto.from(saved);
    }

    @Transactional
    public FindingRcaDto reviewRca(UUID findingId, UUID rcaId, boolean approve, String note, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        FindingRca rca = rcas.findById(rcaId).filter(r -> r.getFinding().getId().equals(findingId))
                .orElseThrow(() -> new ResourceNotFoundException("FindingRca", rcaId.toString()));
        Finding finding = rca.getFinding();
        String section = finding.getReportSection().getId();
        ensureNoImportInProgress(section);
        if (actor.actorId().equals(rca.getSubmittedByUserId()))
            throw new org.springframework.security.access.AccessDeniedException("You cannot review your own RCA");
        var reviewer = rcas.reviewer(ReportType.valueOf(section), findingId, actor.userId(), rca.getReopenEvent().getId())
                .orElseThrow(() -> new ResourceNotFoundException("FindingRca", rcaId.toString()));
        String cm5 = reviewer.cm5();
        boolean isCm5Approver = reviewer.matches();
        if (!actor.admin() && !isCm5Approver)
            throw new org.springframework.security.access.AccessDeniedException("Only the assigned CM5 may review this RCA");
        boolean adminOverride = actor.admin() && !isCm5Approver;
        if ((!approve || adminOverride) && blank(note))
            throw new ValidationException("Explain the rejection or administrator override");
        if (!"PENDING".equals(rca.getStatus()))
            throw new ConflictException("RCA_ALREADY_REVIEWED", "This RCA was already reviewed. Reload the finding.");
        if (note != null && note.length() > 1000)
            throw new ValidationException("Review note exceeds the supported length");
        rca.review(actor.actorId(), approve, note, Instant.now());
        if (!rcas.reviewIfPending(rca))
            throw new ConflictException("RCA_ALREADY_REVIEWED", "This RCA was already reviewed. Reload the finding.");
        events.save(new FindingEvent(UUID.randomUUID(), finding, rca.getReopenEvent().getImportBatch(), rca.getReopenEvent().getSourceRecord(),
                approve ? "RCA_APPROVED" : "RCA_REJECTED", Instant.now(), actor.actorId(),
                adminOverride ? "RCA review completed (admin override for CM5=" + cm5 + ")" : "RCA review completed"));
        String reviewerRole = isCm5Approver ? "CM5" : "ADMIN";
        audit.recordInWorkflowTransaction(actor.actorId(), reviewerRole, "FINDING_RCA_REVIEWED", "FINDING", findingId.toString(),
                "rcaId=" + rcaId + ";decision=" + (approve ? "APPROVED" : "REJECTED") + ";cm5=" + (cm5 == null ? "" : cm5) + ";adminOverride=" + adminOverride);
        return FindingRcaDto.from(rca);
    }

    @Transactional
    public void closeMissing(UUID findingId, String reason, Authentication auth) {
        FindingWorkspaceService.UserContext actor = workspace.context(auth);
        if (!actor.admin())
            throw new org.springframework.security.access.AccessDeniedException("Administrator closure review is required");
        Finding finding = authorizedFinding(findingId, actor);
        ReportType reportType=ReportType.valueOf(finding.getReportSection().getId());
        ensureNoImportInProgress(reportType.name());
        if (!reportFindings.lockFinding(reportType, findingId))
            throw new ResourceNotFoundException("Finding", findingId.toString());
        UUID missingBatchId=reportFindings.latestMissingBatch(reportType,findingId).orElseThrow(() -> new ValidationException("Finding is not missing from a complete snapshot"));
        var missingBatch=batches.findById(missingBatchId).orElseThrow(() -> new ResourceNotFoundException("ImportBatch",missingBatchId.toString()));
        if (!missingBatch.isCompleteSnapshot())
            throw new ValidationException("Only a declared complete snapshot can support this closure");
        if (reason == null || reason.isBlank() || reason.length() > 500)
            throw new ValidationException("Closure reason must contain 1 to 500 characters");
        if ("CLOSED".equals(finding.getLifecycleState())) return;
        Instant now = Instant.now();
        finding.close(actor.actorId(), reason, now);
        reportFindings.updateLifecycle(reportType, finding, missingBatchId);
        events.save(new FindingEvent(UUID.randomUUID(), finding, missingBatch, null, "CLOSED", now, actor.actorId(), "Administrator confirmed absence from complete snapshot"));
        events.save(new FindingEvent(UUID.randomUUID(), finding, missingBatch, null, "RESOLVED", now, actor.actorId(), "Administrator approved resolution after complete snapshot review"));
        audit.recordInWorkflowTransaction(actor.actorId(), "ADMIN", "FINDING_CLOSED", "FINDING", findingId.toString(), "batchId=" + missingBatchId + ";reason=" + reason);
    }

    private Finding authorizedFinding(UUID id, FindingWorkspaceService.UserContext actor) {
        Finding finding = findings.findById(id).orElseThrow(() -> new ResourceNotFoundException("Finding", id.toString()));
        // Take the section lock before checking scope. A pending mapping publish may revoke access.
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            locks.lockShared(finding.getReportSection().getId());
        if ("WITHDRAWN".equals(finding.getLifecycleState())) throw new ResourceNotFoundException("Finding",id.toString());
        if (!actor.admin() && !scopes.hasFindingAccess(actor.userId(), finding.getReportSection().getId(), id))
            throw new ResourceNotFoundException("Finding", id.toString());
        return finding;
    }

    private void validateContext(String section, String ip, String application, String tag, FindingWorkspaceService.UserContext actor) {
        if ("appsec_findings_pt".equals(section)) return;
        if (!Set.of("gcp_va", "internal_va", "wiz_va", "verizon_network_pt", "verizon_gcp_pt").contains(section))
            throw new ValidationException("Comments are not enabled for this report section");
        if (blank(ip) || blank(application) || blank(tag))
            throw new ValidationException("IP, application and AppTag are required");
        if (!reportFindings.existsCurrentContext(ReportType.valueOf(section), ip, application, tag, actor.admin(), actor.userId()))
            throw new ResourceNotFoundException("ReportContext", section + "/" + ip + "/" + application + "/" + tag);
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }
}

