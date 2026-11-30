package com.company.vapt.finding;

import com.company.vapt.finding.repository.FourSnapshotComparisonRepository;
import com.company.vapt.finding.service.FindingWorkspaceService;
import com.company.vapt.finding.service.ReportReconciliationService;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.report.domain.ReportSectionId;
import com.company.vapt.report.domain.ReportSectionRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReportReconciliationServiceTest {
    private final ImportBatchService batches = mock(ImportBatchService.class);
    private final FindingWorkspaceService workspace = mock(FindingWorkspaceService.class);
    private final ReportSectionRegistry sections = mock(ReportSectionRegistry.class);
    private final FourSnapshotComparisonRepository comparisons = mock(FourSnapshotComparisonRepository.class);
    private final ReportReconciliationService service = new ReportReconciliationService(batches, workspace, sections, comparisons);
    private final Authentication authentication = mock(Authentication.class);

    @Test
    void comparesExactlyFourChronologicalSnapshotsWithSqlBackedPageAndScope() {
        List<ImportBatch> versions = List.of(batch(1, false), batch(2, false), batch(3, false), batch(4, true));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("GDP_VA_REPORT")).thenReturn(ReportSectionId.GDP_VA_REPORT);
        when(batches.getCommittedVersions(ReportSectionId.GDP_VA_REPORT)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(91L, "91", false));
        when(comparisons.counts("GDP_VA_REPORT", ids, false, 91L, true))
                .thenReturn(new FourSnapshotComparisonRepository.Counts(2, 3, 1, 1, 2, 1));
        when(comparisons.countIdentities("GDP_VA_REPORT", ids, false, 91L)).thenReturn(1L);
        when(comparisons.page("GDP_VA_REPORT", ids, false, 91L, 0, 25)).thenReturn(List.of());

        var result = service.reconcile("GDP_VA_REPORT", ids, authentication, 0, 25);

        assertThat(result.comparison().newFindings()).isEqualTo(2);
        assertThat(result.comparison().carriedFindings()).isEqualTo(3);
        assertThat(result.comparison().resolvedFindings()).isEqualTo(1);
        assertThat(result.comparison().pendingReview()).isEqualTo(2);
        assertThat(result.comparison().reopenedFindings()).isEqualTo(1);
        assertThat(result.totalIdentities()).isEqualTo(1);
        verify(comparisons).page("GDP_VA_REPORT", ids, false, 91L, 0, 25);
    }

    @Test
    void partialFourthSnapshotNeverReportsResolvedOrPendingReview() {
        List<ImportBatch> versions = List.of(batch(11, false), batch(12, false), batch(13, false), batch(14, false));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("GDP_VA_REPORT")).thenReturn(ReportSectionId.GDP_VA_REPORT);
        when(batches.getCommittedVersions(ReportSectionId.GDP_VA_REPORT)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(7L, "7", false));
        when(comparisons.counts("GDP_VA_REPORT", ids, false, 7L, false))
                .thenReturn(new FourSnapshotComparisonRepository.Counts(0, 1, 0, 0, 0, 0));
        when(comparisons.countIdentities("GDP_VA_REPORT", ids, false, 7L)).thenReturn(0L);
        when(comparisons.page("GDP_VA_REPORT", ids, false, 7L, 0, 25)).thenReturn(List.of());

        var result = service.reconcile("GDP_VA_REPORT", ids, authentication, 0, 25);

        assertThat(result.comparison().resolvedFindings()).isNull();
        assertThat(result.comparison().pendingReview()).isNull();
    }

    @Test
    void clampsRequestedPageToTheLastAvailableComparisonPage() {
        List<ImportBatch> versions = List.of(batch(31, false), batch(32, false), batch(33, false), batch(34, true));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("GDP_VA_REPORT")).thenReturn(ReportSectionId.GDP_VA_REPORT);
        when(batches.getCommittedVersions(ReportSectionId.GDP_VA_REPORT)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(2L, "2", true));
        when(comparisons.counts("GDP_VA_REPORT", ids, true, 2L, true))
                .thenReturn(new FourSnapshotComparisonRepository.Counts(0, 0, 0, 0, 0, 0));
        when(comparisons.countIdentities("GDP_VA_REPORT", ids, true, 2L)).thenReturn(26L);
        when(comparisons.page("GDP_VA_REPORT", ids, true, 2L, 25, 25)).thenReturn(List.of());

        var result = service.reconcile("GDP_VA_REPORT", ids, authentication, Integer.MAX_VALUE, 25);

        assertThat(result.page()).isEqualTo(1);
        assertThat(result.totalPages()).isEqualTo(2);
        verify(comparisons).page("GDP_VA_REPORT", ids, true, 2L, 25, 25);
    }

    @Test
    void rejectsOutOfOrderOrWrongCountSnapshotSelections() {
        List<ImportBatch> versions = List.of(batch(21, false), batch(22, false), batch(23, false), batch(24, true));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("GDP_VA_REPORT")).thenReturn(ReportSectionId.GDP_VA_REPORT);
        when(batches.getCommittedVersions(ReportSectionId.GDP_VA_REPORT)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(2L, "2", true));

        assertThatThrownBy(() -> service.reconcile("GDP_VA_REPORT", List.of(ids.get(0), ids.get(2), ids.get(1), ids.get(3)), authentication, 0, 25))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.reconcile("GDP_VA_REPORT", ids.subList(0, 3), authentication, 0, 25))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(comparisons);
    }

    private ImportBatch batch(int key, boolean complete) {
        ImportBatch batch = mock(ImportBatch.class);
        when(batch.getId()).thenReturn(new UUID(0, key));
        when(batch.getCreatedAt()).thenReturn(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(key * 7L * 86400));
        when(batch.getCompletedAt()).thenReturn(Instant.parse("2026-01-02T00:00:00Z").plusSeconds(key * 7L * 86400));
        when(batch.isCompleteSnapshot()).thenReturn(complete);
        when(batch.getAcceptedRows()).thenReturn(100);
        return batch;
    }
}
