package com.company.vapt.finding.service;

import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.finding.dto.response.FullDashboardDto;
import com.company.vapt.finding.repository.FindingReconciliationRunRepository;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.util.List;

/** Builds the report dashboard and its initial four-snapshot view for one request. */
@Service
public class UnifiedDashboardService {
    private final UniversalDashboardCache dashboardCache;
    private final ReportReconciliationService reconciliation;
    private final FindingReconciliationRunRepository runs;

    public UnifiedDashboardService(UniversalDashboardCache dashboardCache, ReportReconciliationService reconciliation,
            FindingReconciliationRunRepository runs) {
        this.dashboardCache = dashboardCache;
        this.reconciliation = reconciliation;
        this.runs = runs;
    }

    /** Returns all initial dashboard data using the same authenticated request context. */
    public FullDashboardDto getFullDashboard(String sectionId, Authentication auth, String application,
            String appTag, String riskRating, String compliance, String environment, String asset,
            String publicFacing) {
        DashboardDto summary = dashboardCache.getDashboard(sectionId, application, appTag, riskRating,
                compliance, environment, asset, publicFacing, auth);
        var latestRun = runs.findByReportTypeOrderByStartedAtDesc(sectionId).stream()
                .filter(run -> "COMPLETED".equals(run.getStatus())).findFirst().orElse(null);
        if (latestRun != null) {
            long added = latestRun.getBaselineFindings() + latestRun.getNewFindings();
            long reopened = latestRun.getReopenedFindings();
            // Treat any residual open category as carried so these three cards reconcile to current open total.
            long carried = Math.max(0, summary.openFindings() - added - reopened);
            summary = summary.withReconciliationMetrics(added, carried, reopened);
        }
        ReportReconciliationService.Reconciliation available = reconciliation.reconcile(
                sectionId, List.of(), auth, 0, 25);
        List<java.util.UUID> latest = available.versions().stream()
                .skip(Math.max(0, available.versions().size() - 4L))
                .map(ReportReconciliationService.Version::id).toList();
        ReportReconciliationService.Reconciliation comparison = latest.size() == 4
                ? reconciliation.reconcile(sectionId, latest, auth, 0, 25)
                : available;
        return new FullDashboardDto(summary, comparison);
    }
}
