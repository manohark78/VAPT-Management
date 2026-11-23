package com.company.vapt.finding.service;

import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.common.response.PageResponse;
import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.finding.entity.FindingObservation;
import com.company.vapt.finding.repository.FindingObservationRepository;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.report.domain.ReportSectionId;
import com.company.vapt.report.domain.ReportSectionRegistry;
import com.company.vapt.user.service.UserScopeService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Builds report-version comparisons from persisted, section-scoped finding observations. */
@Service
public class ReportReconciliationService {
    private static final int PAGE_SIZE = 100;
    private static final DateTimeFormatter VERSION_LABEL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
    private final ImportBatchService batches;
    private final FindingWorkspaceService workspace;
    private final ReportSectionRegistry sections;
    private final FindingObservationRepository observations;
    private final UserScopeService scopes;

    public ReportReconciliationService(ImportBatchService batches, FindingWorkspaceService workspace,
            ReportSectionRegistry sections, FindingObservationRepository observations, UserScopeService scopes) {
        this.batches = batches;
        this.workspace = workspace;
        this.sections = sections;
        this.observations = observations;
        this.scopes = scopes;
    }

    @Transactional(readOnly = true)
    public Reconciliation reconcile(String sectionKey, UUID olderId, UUID newerId, Authentication auth) {
        ReportSectionId section = sections.resolve(sectionKey);
        List<ImportBatch> committed = batches.getCommittedVersions(section).stream()
                .filter(batch -> batch.getCompletedAt() != null)
                .sorted(Comparator.comparing(ImportBatch::getCompletedAt))
                .toList();
        List<Version> versions = committed.stream().map(batch -> new Version(batch.getId(), batch.getCreatedAt(),
                batch.getCompletedAt(), VERSION_LABEL.format(batch.getCompletedAt()), batch.isCompleteSnapshot())).toList();
        Map<UUID, Set<String>> identityCache = new HashMap<>();
        List<TrendPoint> trend = committed.stream().skip(Math.max(0, committed.size() - 4L))
                .map(batch -> new TrendPoint(batch.getId(), VERSION_LABEL.format(batch.getCompletedAt()),
                        batch.getCompletedAt(), identities(batch, section, auth, identityCache).size())).toList();
        if (olderId == null || newerId == null) return new Reconciliation(versions, trend, null);

        int olderIndex = indexOf(committed, olderId);
        int newerIndex = indexOf(committed, newerId);
        if (olderIndex < 0 || newerIndex < 0 || olderIndex >= newerIndex)
            throw new ValidationException("Select two distinct committed versions in chronological order");

        Set<String> older = identities(committed.get(olderIndex), section, auth, identityCache);
        Set<String> newer = identities(committed.get(newerIndex), section, auth, identityCache);
        Set<String> seenBeforeNewer = new HashSet<>();
        for (int index = 0; index < newerIndex; index++)
            seenBeforeNewer.addAll(identities(committed.get(index), section, auth, identityCache));
        Set<String> seenBeforeOlder = new HashSet<>();
        for (int index = 0; index < olderIndex; index++)
            seenBeforeOlder.addAll(identities(committed.get(index), section, auth, identityCache));

        long newCount = newer.stream().filter(id -> !seenBeforeNewer.contains(id)).count();
        long repeated = newer.stream().filter(older::contains).count();
        long returned = newer.stream().filter(id -> !older.contains(id) && seenBeforeOlder.contains(id)).count();
        ImportBatch newerBatch = committed.get(newerIndex);
        Long resolved = newerBatch.isCompleteSnapshot()
                ? older.stream().filter(id -> !newer.contains(id)).count() : null;
        return new Reconciliation(versions, trend, new Counts(newCount, repeated, resolved, returned,
                "APPSEC_FINDINGS_PT".equals(section.name()) ? "Finding ID" : "UID"));
    }

    private Set<String> identities(ImportBatch batch, ReportSectionId section, Authentication auth,
            Map<UUID, Set<String>> cache) {
        return cache.computeIfAbsent(batch.getId(), ignored -> {
            Set<String> result = new HashSet<>();
            if (section == ReportSectionId.APPSEC_FINDINGS_PT) {
                FindingWorkspaceService.UserContext user = workspace.context(auth);
                for (FindingObservation observation : observations.findByImportBatchIdOrderBySourceRecordSourceRowNumberAsc(batch.getId())) {
                    boolean permitted = user.admin() || scopes.hasAccess(user.userId(), observation.getIpAddress(), observation.getApplicationName());
                    if (permitted && observation.getSourceRecord() != null && observation.getSourceRecord().getSourceIdentity() != null)
                        result.add(observation.getSourceRecord().getSourceIdentity().trim());
                }
                return result;
            }
            Instant completedAt = batch.getCompletedAt();
            if (completedAt == null) return result;
            PageResponse<FindingRowDto> page = workspace.history(section.name(), auth, completedAt, 0, PAGE_SIZE);
            append(page, batch.getId(), result);
            for (int index = 1; index < page.totalPages(); index++)
                append(workspace.history(section.name(), auth, completedAt, index, PAGE_SIZE), batch.getId(), result);
            return result;
        });
    }

    private void append(PageResponse<FindingRowDto> page, UUID batchId, Set<String> result) {
        for (FindingRowDto finding : page.content()) {
            if (batchId.equals(finding.importBatchId()) && finding.sourceUid() != null && !finding.sourceUid().isBlank())
                result.add(finding.sourceUid().trim());
        }
    }

    private int indexOf(List<ImportBatch> batches, UUID id) {
        for (int index = 0; index < batches.size(); index++)
            if (batches.get(index).getId().equals(id)) return index;
        return -1;
    }

    public record Version(UUID id, Instant createdAt, Instant completedAt, String label, boolean completeSnapshot) { }
    public record TrendPoint(UUID id, String label, Instant completedAt, int totalFindings) { }
    public record Counts(long newFindings, long repeatedFindings, Long resolvedFindings,
            long returnedFindings, String identityField) { }
    public record Reconciliation(List<Version> versions, List<TrendPoint> trend, Counts comparison) { }
}
