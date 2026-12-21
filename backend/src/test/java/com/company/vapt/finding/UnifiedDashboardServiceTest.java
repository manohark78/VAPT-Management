package com.company.vapt.finding;

import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.finding.service.ReportReconciliationService;
import com.company.vapt.finding.service.UnifiedDashboardService;
import com.company.vapt.finding.service.UniversalDashboardCache;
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
    void reconciliationCardsUseScopedTrendCounts() {
        String sectionId = "gcp_va";
        Instant now = Instant.now();
        ReportSection section = new ReportSection(sectionId, "GCP VA", null, ReconciliationType.UID_BASED, true);
        DashboardDto dashboard = new DashboardDto(sectionId, now, 12, 4, null, null, null,
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        UniversalDashboardCache dashboardCache = mock(UniversalDashboardCache.class);
        ReportReconciliationService reconciliation = mock(ReportReconciliationService.class);
        var auth = new UsernamePasswordAuthenticationToken("admin", "unused");
        when(dashboardCache.getDashboard(eq(sectionId), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), eq(auth)))
                .thenReturn(dashboard);
        when(reconciliation.reconcile(eq(sectionId), anyList(), eq(auth), eq(0), eq(25)))
                .thenReturn(new ReportReconciliationService.Reconciliation(
                        List.of(), List.of(new ReportReconciliationService.TrendPoint(UUID.randomUUID(), "2026-12-20", now,
                                12, 4, 2, 1, 4)), null, List.of(), 0, 0, 0, 4));

        var result = new UnifiedDashboardService(dashboardCache, reconciliation)
                .getFullDashboard(sectionId, auth, null, null, null, null, null, null, null);

        assertThat(result.dashboard().newFindings()).isEqualTo(2);
        assertThat(result.dashboard().carriedFindings()).isEqualTo(4);
        assertThat(result.dashboard().reopenedFindings()).isEqualTo(1);
    }
}
