package com.company.vapt.finding.service;

import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.finding.dto.response.FullDashboardDto;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.List;

/** Builds the report dashboard and scoped reconciliation trend for one request. */
@Service
public class UnifiedDashboardService {
    private final UniversalDashboardCache dashboardCache;
    private final ReportReconciliationService reconciliation;

    public UnifiedDashboardService(UniversalDashboardCache dashboardCache, ReportReconciliationService reconciliation) {
        this.dashboardCache = dashboardCache;
        this.reconciliation = reconciliation;
    }

    /** Returns all initial dashboard data using the same authenticated request context. */
    public FullDashboardDto getFullDashboard(String sectionId, Authentication auth, String application,
            String appTag, String riskRating, String compliance, String environment, String asset,
            String publicFacing) {
        DashboardDto summary = dashboardCache.getDashboard(sectionId, application, appTag, riskRating,
                compliance, environment, asset, publicFacing, auth);
        ReportReconciliationService.Reconciliation available = reconciliation.reconcile(
                sectionId, List.of(), auth, 0, 25);
        if (!available.trend().isEmpty()) {
            var latest = available.trend().get(available.trend().size() - 1);
            summary = summary.withReconciliationMetrics(latest.newFindings(), latest.carriedForwardFindings(), latest.reopenedFindings());
        }
        return new FullDashboardDto(summary, available);
    }

    /** Returns the cached dashboard summary without waiting for reconciliation data. */
    public DashboardDto getDashboardSummary(String sectionId, Authentication auth, String application,
            String appTag, String riskRating, String compliance, String environment, String asset,
            String publicFacing) {
        return dashboardCache.getDashboard(sectionId, application, appTag, riskRating, compliance,
                environment, asset, publicFacing, auth);
    }

    public void invalidate(String sectionId) {
        dashboardCache.invalidate(sectionId);
    }

    public void invalidateAll() {
        dashboardCache.invalidateAll();
    }
}
