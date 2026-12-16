package com.company.vapt.finding;

import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.finding.entity.FindingReconciliationRun;
import com.company.vapt.finding.repository.FindingReconciliationRunRepository;
import com.company.vapt.finding.service.ReportReconciliationService;
import com.company.vapt.finding.service.UnifiedDashboardService;
import com.company.vapt.finding.service.UniversalDashboardCache;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.entity.ReportSection;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UnifiedDashboardServiceTest {

    @Test
    void reconciliationCardsUseRunCountsInsteadOfResidualOpenFindingArithmetic() {
        String sectionId = "gcp_va";
        Instant now = Instant.now();
        ReportSection section = new ReportSection(sectionId, "GCP VA", null, ReconciliationType.UID_BASED, true);
        SourceFile source = new SourceFile(UUID.randomUUID(), "report.csv", "report.csv", 1,
                "text/csv", "csv", "hash", "admin");
        ImportBatch batch = new ImportBatch(UUID.randomUUID(), section, source);
        FindingReconciliationRun run = new FindingReconciliationRun(UUID.randomUUID(), batch, section,
                "admin", "correlation", now);
        run.complete(20, 2, 3, 4, 1, 5, 1, 0, 0, now);

        DashboardDto dashboard = new DashboardDto(sectionId, now, 12, 4, null, null, null,
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        UniversalDashboardCache dashboardCache = mock(UniversalDashboardCache.class);
        ReportReconciliationService reconciliation = mock(ReportReconciliationService.class);
        FindingReconciliationRunRepository runs = mock(FindingReconciliationRunRepository.class);
        var auth = new UsernamePasswordAuthenticationToken("admin", "unused");
        when(dashboardCache.getDashboard(eq(sectionId), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), eq(auth)))
                .thenReturn(dashboard);
        when(runs.findByReportTypeOrderByStartedAtDesc(sectionId)).thenReturn(List.of(run));
        when(reconciliation.reconcile(eq(sectionId), anyList(), eq(auth), eq(0), eq(25)))
                .thenReturn(new ReportReconciliationService.Reconciliation(
                        List.of(), List.of(), null, List.of(), 0, 0, 0, 4));

        var result = new UnifiedDashboardService(dashboardCache, reconciliation, runs)
                .getFullDashboard(sectionId, auth, null, null, null, null, null, null, null);

        assertThat(result.dashboard().newFindings()).isEqualTo(5);
        assertThat(result.dashboard().carriedFindings()).isEqualTo(4);
        assertThat(result.dashboard().reopenedFindings()).isEqualTo(1);
    }
}
