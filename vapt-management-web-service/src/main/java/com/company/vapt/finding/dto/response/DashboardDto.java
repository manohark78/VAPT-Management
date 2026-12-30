package com.company.vapt.finding.dto.response;

import java.time.Instant;
import java.util.Map;

public record DashboardDto(String reportSectionId, Instant asOf, long openFindings, long closedFindings,
        Long newFindings, Long carriedFindings, Long reopenedFindings,
        Map<String,Long> riskRating, Map<String,Long> complianceStatus, Map<String,Long> applications,
        Map<String,Long> appTags, Map<String,Long> environments, Map<String,Long> riskScores,
        Map<String,Long> severities, Map<String,Long> remediation, Map<String,Long> assets,
        Map<String,Long> publicFacingApplications) {
    public DashboardDto withReconciliationMetrics(Long added, Long carried, Long reopened) {
        return new DashboardDto(reportSectionId, asOf, openFindings, closedFindings, added, carried, reopened,
                riskRating, complianceStatus, applications, appTags, environments, riskScores,
                severities, remediation, assets, publicFacingApplications);
    }
}

