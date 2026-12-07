package com.company.vapt.finding.dto.response;

import java.time.Instant;
import java.util.Map;

public record DashboardDto(String reportSectionId, Instant asOf, long openFindings, long closedFindings,
        Map<String,Long> riskRating, Map<String,Long> complianceStatus, Map<String,Long> applications,
        Map<String,Long> appTags, Map<String,Long> environments, Map<String,Long> riskScores,
        Map<String,Long> severities, Map<String,Long> remediation, Map<String,Long> assets,
        Map<String,Long> publicFacingApplications) { }

