package com.company.vapt.finding;

import com.company.vapt.common.response.PageResponse;
import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.finding.service.FindingWorkspaceService;
import com.company.vapt.finding.service.ReportReconciliationService;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.report.domain.ReportSectionId;
import com.company.vapt.report.domain.ReportSectionRegistry;
import com.company.vapt.user.service.UserScopeService;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ReportReconciliationServiceTest {
    private final ImportBatchService batches = mock(ImportBatchService.class);
    private final FindingWorkspaceService workspace = mock(FindingWorkspaceService.class);
    private final ReportSectionRegistry sections = mock(ReportSectionRegistry.class);
    private final UserScopeService scopes = mock(UserScopeService.class);
    private final ReportReconciliationService service = new ReportReconciliationService(
            batches, workspace, sections, mock(com.company.vapt.finding.repository.FindingObservationRepository.class), scopes);
    private final Authentication authentication = mock(Authentication.class);

    @Test
    void comparesStableUidAndOnlyResolvesFromCompleteCommittedNewerVersion() {
        ImportBatch first = batch(1, "2026-01-01T00:00:00Z", false);
        ImportBatch older = batch(2, "2026-02-01T00:00:00Z", false);
        ImportBatch newer = batch(3, "2026-03-01T00:00:00Z", true);
        List<ImportBatch> versions = List.of(first, older, newer);
        when(sections.resolve("GDP_VA_REPORT")).thenReturn(ReportSectionId.GDP_VA_REPORT);
        when(batches.getCommittedVersions(ReportSectionId.GDP_VA_REPORT)).thenReturn(versions);
        when(workspace.history(eq("GDP_VA_REPORT"), same(authentication), any(Instant.class), eq(0), eq(100)))
                .thenAnswer(call -> {
                    Instant point = call.getArgument(2);
                    if (point.equals(first.getCompletedAt())) return page(rows(first.getId(), "D", "X"));
                    if (point.equals(older.getCompletedAt())) return page(rows(older.getId(), "A", "B"));
                    return page(rows(newer.getId(), "A", "C", "D"));
                });

        var result = service.reconcile("GDP_VA_REPORT", older.getId(), newer.getId(), authentication);

        assertThat(result.comparison().identityField()).isEqualTo("UID");
        assertThat(result.comparison().newFindings()).isEqualTo(1);
        assertThat(result.comparison().repeatedFindings()).isEqualTo(1);
        assertThat(result.comparison().returnedFindings()).isEqualTo(1);
        assertThat(result.comparison().resolvedFindings()).isEqualTo(1);
        verify(workspace, times(3)).history(eq("GDP_VA_REPORT"), same(authentication), any(Instant.class), eq(0), eq(100));
    }

    @Test
    void leavesResolvedUnclassifiedWhenNewerSnapshotIsPartial() {
        ImportBatch older = batch(4, "2026-02-01T00:00:00Z", false);
        ImportBatch newer = batch(5, "2026-03-01T00:00:00Z", false);
        when(sections.resolve("GDP_VA_REPORT")).thenReturn(ReportSectionId.GDP_VA_REPORT);
        when(batches.getCommittedVersions(ReportSectionId.GDP_VA_REPORT)).thenReturn(List.of(older, newer));
        when(workspace.history(eq("GDP_VA_REPORT"), same(authentication), any(Instant.class), eq(0), eq(100)))
                .thenAnswer(call -> page(call.getArgument(2).equals(older.getCompletedAt())
                        ? rows(older.getId(), "A", "B") : rows(newer.getId(), "A")));

        var result = service.reconcile("GDP_VA_REPORT", older.getId(), newer.getId(), authentication);

        assertThat(result.comparison().resolvedFindings()).isNull();
    }

    private ImportBatch batch(int key, String completed, boolean complete) {
        ImportBatch batch = mock(ImportBatch.class);
        UUID id = new UUID(0, key);
        Instant createdAt = Instant.parse(completed).minusSeconds(60);
        when(batch.getId()).thenReturn(id);
        when(batch.getCreatedAt()).thenReturn(createdAt);
        when(batch.getCompletedAt()).thenReturn(Instant.parse(completed));
        when(batch.isCompleteSnapshot()).thenReturn(complete);
        SourceFile file = mock(SourceFile.class);
        when(file.getOriginalFilename()).thenReturn("report-" + key + ".xlsx");
        when(batch.getSourceFile()).thenReturn(file);
        return batch;
    }

    private PageResponse<FindingRowDto> page(List<FindingRowDto> rows) {
        return new PageResponse<>(rows, 0, 100, rows.size(), rows.isEmpty() ? 0 : 1, true);
    }

    private List<FindingRowDto> rows(UUID batchId, String... identities) {
        return java.util.Arrays.stream(identities).map(identity -> {
            FindingRowDto row = mock(FindingRowDto.class);
            when(row.importBatchId()).thenReturn(batchId);
            when(row.sourceUid()).thenReturn(identity);
            return row;
        }).toList();
    }
}
