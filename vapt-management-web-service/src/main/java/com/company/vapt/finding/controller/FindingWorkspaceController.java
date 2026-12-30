package com.company.vapt.finding.controller;

import com.company.vapt.finding.dto.response.CommentGroupDto;
import com.company.vapt.finding.dto.response.CommentIpDto;
import com.company.vapt.finding.dto.response.CommentApplicationDto;
import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.finding.dto.response.FindingCommentDto;
import com.company.vapt.finding.dto.response.FindingHistoryItemDto;
import com.company.vapt.finding.dto.response.FindingRcaDto;
import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.finding.entity.Finding;

import com.company.vapt.common.response.ApiResponse;
import com.company.vapt.common.response.PageResponse;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.finding.dto.response.*;
import com.company.vapt.finding.service.FindingWorkspaceService;
import com.company.vapt.finding.repository.FindingReadRepository;
import com.company.vapt.finding.service.FindingWorkflowService;
import com.company.vapt.finding.service.ReportReconciliationService;
import com.company.vapt.finding.entity.FindingRemediationAction;
import com.company.vapt.finding.entity.FindingRca;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.MDC;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@PreAuthorize("hasAnyRole('ADMIN','USER','EXECUTIVE')")
public class FindingWorkspaceController {
    private final FindingWorkspaceService workspace; private final FindingWorkflowService workflow;
    private final ReportReconciliationService reconciliation;
    private final com.company.vapt.finding.service.UnifiedDashboardService unifiedDashboard;

    public FindingWorkspaceController(FindingWorkspaceService workspace, FindingWorkflowService workflow,
            ReportReconciliationService reconciliation,
            com.company.vapt.finding.service.UnifiedDashboardService unifiedDashboard) {
        this.workspace=workspace; this.workflow=workflow; this.reconciliation=reconciliation;
        this.unifiedDashboard=unifiedDashboard;
    }

    @GetMapping("/api/reports/{reportType}/dashboard/full")
    public ResponseEntity<ApiResponse<FullDashboardDto>> fullDashboard(
            @PathVariable("reportType") String sectionId, Authentication auth,
            @RequestParam(required=false) String application, @RequestParam(required=false) String appTag,
            @RequestParam(required=false) String riskRating, @RequestParam(required=false) String compliance,
            @RequestParam(required=false) String environment, @RequestParam(required=false) String asset,
            @RequestParam(required=false) String publicFacing) {
        return ResponseEntity.ok(ApiResponse.ok(unifiedDashboard.getFullDashboard(sectionId, auth, application,
                appTag, riskRating, compliance, environment, asset, publicFacing), correlation()));
    }

    @GetMapping("/api/reports/{reportType}/dashboard/date-coverage")
    public ApiResponse<List<com.company.vapt.finding.repository.FindingReadRepository.DateCoverage>> dateCoverage(
            @PathVariable String reportType,Authentication auth,@RequestParam(required=false) String application,
            @RequestParam(required=false) String appTag,@RequestParam(required=false) String riskRating,
            @RequestParam(required=false) String compliance,@RequestParam(required=false) String environment,
            @RequestParam(required=false) String asset,@RequestParam(required=false) String publicFacing) {
        return ApiResponse.ok(workspace.coverage(reportType,auth,application,appTag,riskRating,compliance,environment,asset,publicFacing),correlation());
    }

    @GetMapping("/api/reports/{reportType}/dashboard/date-coverage/findings")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ApiResponse<List<FindingReadRepository.CoverageFinding>> coverageFindings(
            @PathVariable String reportType, Authentication auth, @ModelAttribute FindingReadRepository.CoverageQuery query,
            @RequestParam(required=false) String email, @RequestParam String owner, @RequestParam String app,
            @RequestParam String metric, @RequestParam(defaultValue="0") int page) {
        return ApiResponse.ok(workflow.coverageFindings(reportType,auth,query,email,owner,app,metric,page),correlation());
    }

    @GetMapping("/api/reports/{reportType}/dashboard/summary")
    public ResponseEntity<ApiResponse<DashboardDto>> dashboardSummary(
            @PathVariable("reportType") String sectionId, Authentication auth,
            @RequestParam(required=false) String application, @RequestParam(required=false) String appTag,
            @RequestParam(required=false) String riskRating, @RequestParam(required=false) String compliance,
            @RequestParam(required=false) String environment, @RequestParam(required=false) String asset,
            @RequestParam(required=false) String publicFacing) {
        return ResponseEntity.ok(ApiResponse.ok(unifiedDashboard.getDashboardSummary(sectionId, auth,
                application, appTag, riskRating, compliance, environment, asset, publicFacing), correlation()));
    }

    @GetMapping("/api/reports/{reportType}/dashboard/reconciliation")
    public ResponseEntity<ApiResponse<ReportReconciliationService.Reconciliation>> reconciliation(
            @PathVariable("reportType") String sectionId, @RequestParam(required=false) UUID snapshot1,
            @RequestParam(required=false) UUID snapshot2, @RequestParam(required=false) UUID snapshot3,
            @RequestParam(required=false) UUID snapshot4, @RequestParam(value="snapshots", required=false) List<UUID> snapshots,
            @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="25") int size, Authentication auth) {
        List<UUID> selected = snapshots != null ? snapshots : snapshot1 == null && snapshot2 == null && snapshot3 == null && snapshot4 == null
                ? List.of() : java.util.Arrays.asList(snapshot1, snapshot2, snapshot3, snapshot4);
        return ResponseEntity.ok(ApiResponse.ok(reconciliation.reconcile(sectionId, selected, auth, page, size), correlation()));
    }
@GetMapping("/api/reports/{reportType}/data")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<PageResponse<FindingRowDto>>> data(@PathVariable("reportType") String sectionId,Authentication auth,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,
            @RequestParam(defaultValue="observedAt") String sort,@RequestParam(defaultValue="desc") String direction,
            @RequestParam(required=false) String ip,@RequestParam(required=false) String application,
            @RequestParam(required=false) String appTag,@RequestParam(required=false) String riskRating,
            @RequestParam(required=false) String severity,@RequestParam(required=false) String compliance,@RequestParam(required=false) String environment,
            @RequestParam(required=false) String query) {
        return ResponseEntity.ok(ApiResponse.ok(workspace.data(sectionId,auth,page,Math.max(1,Math.min(1000,size)),sort,direction,ip,application,appTag,riskRating,severity,compliance,environment,query),correlation()));
    }
@GetMapping("/api/reports/{reportType}/data/filter-options")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<java.util.Map<String,List<String>>>> dataFilterOptions(
            @PathVariable("reportType") String sectionId, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(workspace.filterOptions(sectionId, auth), correlation()));
    }
@GetMapping("/api/reports/{reportType}/history")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<PageResponse<FindingRowDto>>> history(@PathVariable("reportType") String sectionId,Authentication auth,
            @RequestParam(required=false) Instant asOf,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        return ResponseEntity.ok(ApiResponse.ok(workspace.history(sectionId,auth,asOf,page,size),correlation()));
    }
@GetMapping("/api/reports/{reportType}/comments")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<PageResponse<FindingCommentDto>>> comments(@PathVariable("reportType") String sectionId,Authentication auth,
            @RequestParam String ip,@RequestParam String application,@RequestParam String appTag,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        return ResponseEntity.ok(ApiResponse.ok(workflow.comments(sectionId,ip,application,appTag,auth,page,size),correlation()));
    }
@GetMapping("/api/reports/{reportType}/comments/ips")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<PageResponse<CommentIpDto>>> commentIps(@PathVariable("reportType") String sectionId,
            Authentication auth, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="50") int size) {
        return ResponseEntity.ok(ApiResponse.ok(workspace.commentIps(sectionId,auth,page,size),correlation()));
    }

@GetMapping("/api/reports/{reportType}/comments/ips/summary")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<FindingWorkspaceService.CommentIpSummary>> commentIpSummary(
            @PathVariable("reportType") String sectionId, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(workspace.commentIpSummary(sectionId,auth),correlation()));
    }

@GetMapping("/api/reports/{reportType}/comments/applications")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<PageResponse<CommentApplicationDto>>> commentApplications(@PathVariable("reportType") String sectionId,
            @RequestParam String ip, Authentication auth, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="50") int size) {
        return ResponseEntity.ok(ApiResponse.ok(workspace.commentApplications(sectionId,ip,auth,page,size),correlation()));
    }

@GetMapping("/api/reports/{reportType}/comments/groups")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<PageResponse<CommentGroupDto>>> commentGroups(@PathVariable("reportType") String sectionId,Authentication auth,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,
            @RequestParam(required=false) String ip,@RequestParam(required=false) String application,
            @RequestParam(required=false) String appTag,@RequestParam(required=false) String riskRating,
            @RequestParam(required=false) String severity,@RequestParam(required=false) String compliance,
            @RequestParam(required=false) String environment,@RequestParam(required=false) String query) {
        return ResponseEntity.ok(ApiResponse.ok(workspace.commentGroups(sectionId,auth,page,size,ip,application,appTag,riskRating,severity,compliance,environment,query),correlation()));
    }
    @PutMapping("/api/findings/comments/{commentId}")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<FindingCommentDto>> editComment(@PathVariable UUID commentId, Authentication auth, @Valid @RequestBody EditCommentRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(workflow.editComment(commentId,request.text(),request.version(),auth),correlation()));
    }
    @DeleteMapping("/api/findings/comments/{commentId}")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<String>> deleteComment(@PathVariable UUID commentId, @RequestParam long version, Authentication auth) {
        workflow.deleteComment(commentId,version,auth);
        return ResponseEntity.ok(ApiResponse.ok("DELETED",correlation()));
    }
    @GetMapping("/api/findings/comments/{commentId}/history")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<List<FindingCommentRevisionDto>>> commentHistory(@PathVariable UUID commentId, Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(workflow.commentHistory(commentId,auth),correlation()));
    }

    @GetMapping("/api/findings/{findingId}/comments")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<PageResponse<FindingCommentDto>>> findingComments(@PathVariable UUID findingId,
            Authentication auth, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="50") int size) {
        return ResponseEntity.ok(ApiResponse.ok(workflow.commentsForFinding(findingId,auth,page,size),correlation()));
    }

    @PostMapping("/api/findings/{findingId}/remediation")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<RemediationDto>> remediation(@PathVariable UUID findingId,Authentication auth,@Valid @RequestBody RemediationRequest request) {
        FindingRemediationAction a=workflow.updateRemediation(findingId,request.action(),request.selectedDate(),request.expectedActionId(),request.comment(),request.commentKey(),auth);
        unifiedDashboard.invalidate(a.getFinding().getReportSection().getId());
        return ResponseEntity.ok(ApiResponse.ok(new RemediationDto(a.getId(),findingId,
                FindingRemediationAction.apiActionType(a.getActionType()),a.getSelectedDate(),a.getActorUserId(),a.getCreatedAt()),correlation()));
    }
    @GetMapping("/api/findings/{findingId}/remediation/version")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<UUID>> remediationVersion(@PathVariable UUID findingId,Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(workflow.currentRemediationVersion(findingId,auth),correlation()));
    }
    @PostMapping("/api/reports/{reportType}/comments/bulk-preview")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ApiResponse<FindingWorkflowService.BulkPreview> preview(@PathVariable String reportType,
            @Valid @RequestBody FindingWorkflowService.BulkFilter filter,Authentication auth) {
        return ApiResponse.ok(workflow.preview(reportType,filter,auth),correlation());
    }
    @PostMapping("/api/reports/{reportType}/comments/bulk-remediation")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<BulkRemediationDto>> bulkRemediation(@PathVariable("reportType") String sectionId,
            Authentication auth, @Valid @RequestBody BulkRemediationRequest request) {
        int updated = workflow.bulkUpdateRemediationForGroup(sectionId,request.filter(),request.revision(),request.action(), request.selectedDate(), request.comment(), auth);
        unifiedDashboard.invalidate(sectionId);
        return ResponseEntity.ok(ApiResponse.ok(new BulkRemediationDto(updated), correlation()));
    }
    @GetMapping("/api/findings/{findingId}/history")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<List<FindingHistoryItemDto>>> findingHistory(@PathVariable UUID findingId,Authentication auth) {
        return ResponseEntity.ok(ApiResponse.ok(workflow.history(findingId,auth),correlation()));
    }
    @GetMapping("/api/reports/{reportType}/rca-queue")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ApiResponse<List<com.company.vapt.finding.repository.FindingRcaRepository.RcaTask>> rcaQueue(
            @PathVariable String reportType, Authentication auth, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="false") boolean reviewOnly) {
        return ApiResponse.ok(workflow.rcaQueue(reportType,auth,page,reviewOnly),correlation());
    }

    @PostMapping("/api/findings/{findingId}/rca")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<FindingRcaDto>> submitRca(@PathVariable UUID findingId,Authentication auth,@Valid @RequestBody RcaRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(workflow.submitRca(findingId,request.reopenEventId(),request.cause(),request.correction(),request.prevention(),request.targetDate(),auth),correlation()));
    }
    @PostMapping({"/api/findings/{findingId}/rca/{rcaId}/review", "/api/admin/findings/{findingId}/rca/{rcaId}/review"})
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<ApiResponse<FindingRcaDto>> reviewRca(@PathVariable UUID findingId,@PathVariable UUID rcaId,Authentication auth,@Valid @RequestBody RcaReviewRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(workflow.reviewRca(findingId,rcaId,request.approve(),request.note(),auth),correlation()));
    }
    @PostMapping("/api/admin/findings/{findingId}/close")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<String>> closeMissing(@PathVariable UUID findingId,Authentication auth,@Valid @RequestBody CloseRequest request) {
        workflow.closeMissing(findingId,request.reason(),auth);
        return ResponseEntity.ok(ApiResponse.ok("CLOSED",correlation()));
    }

    private String correlation(){String id=MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);return id==null?"unknown":id;}
    public record EditCommentRequest(@NotBlank @Size(max=10000) String text, @jakarta.validation.constraints.NotNull Long version) { }
    public record RemediationRequest(@NotBlank String action,LocalDate selectedDate,UUID expectedActionId,@NotBlank @Size(max=10000) String comment,UUID commentKey) { }
    public record BulkRemediationRequest(@Valid @jakarta.validation.constraints.NotNull FindingWorkflowService.BulkFilter filter,
            @jakarta.validation.constraints.NotNull UUID revision, @NotBlank String action, LocalDate selectedDate,
            @NotBlank @jakarta.validation.constraints.Size(max=10000) String comment) { }
    public record BulkRemediationDto(int updatedCount) { }
    public record RcaRequest(@jakarta.validation.constraints.NotNull UUID reopenEventId,
                             @NotBlank @Size(max=3900) String cause,
                             @NotBlank @Size(max=2900) String correction,
                             @NotBlank @Size(max=2900) String prevention,
                             @jakarta.validation.constraints.NotNull LocalDate targetDate) { }
    public record RcaReviewRequest(@jakarta.validation.constraints.NotNull Boolean approve,@Size(max=1000) String note) { }
    public record CloseRequest(@NotBlank @Size(max=500) String reason) { }
    public record RemediationDto(UUID id,UUID findingId,String action,LocalDate selectedDate,String actorUserId,Instant createdAt) { }
}

