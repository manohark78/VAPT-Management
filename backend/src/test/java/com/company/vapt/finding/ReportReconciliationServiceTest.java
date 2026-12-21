package com.company.vapt.finding;

import com.company.vapt.finding.repository.FourSnapshotComparisonRepository;
import com.company.vapt.finding.repository.ReconciliationTrendRepository;
import com.company.vapt.finding.service.FindingWorkspaceService;
import com.company.vapt.finding.service.ReportReconciliationService;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.report.domain.ReportType;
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
    private final ReconciliationTrendRepository trends = mock(ReconciliationTrendRepository.class);
    private final ReportReconciliationService service = new ReportReconciliationService(batches, workspace, sections, comparisons, trends);
    private final Authentication authentication = mock(Authentication.class);

    @Test
    void returnsAllFiveLifecycleTrendMetricsPerCommittedReport() {
        List<ImportBatch> versions = List.of(batch(41, true), batch(42, true));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("gcp_va")).thenReturn(ReportType.gcp_va);
        when(batches.getCommittedVersions(ReportType.gcp_va)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(2L, "2", true));
        when(trends.findByBatches(ReportType.gcp_va, ids, true, 2L)).thenReturn(java.util.Map.of(
                ids.get(0), new ReconciliationTrendRepository.TrendCounts(10, 2, 3, 1, 4),
                ids.get(1), new ReconciliationTrendRepository.TrendCounts(8, 4, 1, 2, 3)));

        var result = service.reconcile("gcp_va", List.of(), authentication, 0, 25);

        assertThat(result.trend()).hasSize(2);
        assertThat(result.trend().get(0).openFindings()).isEqualTo(10);
        assertThat(result.trend().get(0).closedFindings()).isEqualTo(2);
        assertThat(result.trend().get(0).newFindings()).isEqualTo(3);
        assertThat(result.trend().get(0).reopenedFindings()).isEqualTo(1);
        assertThat(result.trend().get(0).carriedForwardFindings()).isEqualTo(4);
    }

    @Test
    void comparesExactlyFourChronologicalSnapshotsWithSqlBackedPageAndScope() {
        List<ImportBatch> versions = List.of(batch(1, true), batch(2, true), batch(3, true), batch(4, true));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("gcp_va")).thenReturn(ReportType.gcp_va);
        when(batches.getCommittedVersions(ReportType.gcp_va)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(91L, "91", false));
        when(comparisons.counts("gcp_va", ids, false, 91L, true))
                .thenReturn(new FourSnapshotComparisonRepository.Counts(2, 3, 1, 1, 2, 1));
        when(comparisons.countIdentities("gcp_va", ids, false, 91L)).thenReturn(1L);
        when(comparisons.page("gcp_va", ids, false, 91L, 0, 25)).thenReturn(List.of());

        var result = service.reconcile("gcp_va", ids, authentication, 0, 25);

        assertThat(result.comparison().newFindings()).isEqualTo(2);
        assertThat(result.comparison().carriedFindings()).isEqualTo(3);
        assertThat(result.comparison().resolvedFindings()).isEqualTo(1);
        assertThat(result.comparison().pendingReview()).isEqualTo(2);
        assertThat(result.comparison().reopenedFindings()).isEqualTo(1);
        assertThat(result.totalIdentities()).isEqualTo(1);
        verify(comparisons).page("gcp_va", ids, false, 91L, 0, 25);
    }

    @Test
    void rejectsPartialSnapshotsBeforeComparison() {
        List<ImportBatch> versions = List.of(batch(11, false), batch(12, false), batch(13, false), batch(14, false));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("gcp_va")).thenReturn(ReportType.gcp_va);
        when(batches.getCommittedVersions(ReportType.gcp_va)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(7L, "7", false));
        assertThatThrownBy(() -> service.reconcile("gcp_va", ids, authentication, 0, 25))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("partial uploads must be grouped");
        verifyNoInteractions(comparisons);
    }

    @Test
    void clampsRequestedPageToTheLastAvailableComparisonPage() {
        List<ImportBatch> versions = List.of(batch(31, true), batch(32, true), batch(33, true), batch(34, true));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("gcp_va")).thenReturn(ReportType.gcp_va);
        when(batches.getCommittedVersions(ReportType.gcp_va)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(2L, "2", true));
        when(comparisons.counts("gcp_va", ids, true, 2L, true))
                .thenReturn(new FourSnapshotComparisonRepository.Counts(0, 0, 0, 0, 0, 0));
        when(comparisons.countIdentities("gcp_va", ids, true, 2L)).thenReturn(26L);
        when(comparisons.page("gcp_va", ids, true, 2L, 25, 25)).thenReturn(List.of());

        var result = service.reconcile("gcp_va", ids, authentication, Integer.MAX_VALUE, 25);

        assertThat(result.page()).isEqualTo(1);
        assertThat(result.totalPages()).isEqualTo(2);
        verify(comparisons).page("gcp_va", ids, true, 2L, 25, 25);
    }

    @Test
    void rejectsOutOfOrderOrDuplicateSnapshotSelections() {
        List<ImportBatch> versions = List.of(batch(21, true), batch(22, true), batch(23, true), batch(24, true));
        List<UUID> ids = versions.stream().map(ImportBatch::getId).toList();
        when(sections.resolve("gcp_va")).thenReturn(ReportType.gcp_va);
        when(batches.getCommittedVersions(ReportType.gcp_va)).thenReturn(versions);
        when(workspace.context(authentication)).thenReturn(new FindingWorkspaceService.UserContext(2L, "2", true));

        assertThatThrownBy(() -> service.reconcile("gcp_va", List.of(ids.get(0), ids.get(2), ids.get(1), ids.get(3)), authentication, 0, 25))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.reconcile("gcp_va", List.of(ids.get(0), ids.get(1), ids.get(1)), authentication, 0, 25))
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
