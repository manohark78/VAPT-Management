package com.company.vapt.finding.dto.response;

import com.company.vapt.finding.service.ReportReconciliationService;

/** Combined report dashboard payload for the initial dashboard view. */
public record FullDashboardDto(DashboardDto dashboard,
        ReportReconciliationService.Reconciliation reconciliation) {
}
