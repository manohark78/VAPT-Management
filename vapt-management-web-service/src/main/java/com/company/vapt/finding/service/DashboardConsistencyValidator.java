package com.company.vapt.finding.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/** Logs dashboard aggregation drift when metrics disagree with the open-finding population. */
public final class DashboardConsistencyValidator {
    private static final Logger log = LoggerFactory.getLogger(DashboardConsistencyValidator.class);
    private DashboardConsistencyValidator() { }

    public static void validate(String reportType, Map<String, Long> lifecycle,
            List<Map<String, Long>> groupedMetrics) {
        long openFindings = lifecycle.getOrDefault("OPEN", 0L);
        for (int index = 0; index < groupedMetrics.size(); index++) {
            long total = groupedMetrics.get(index).values().stream().mapToLong(Long::longValue).sum();
            if (total != openFindings) {
                log.warn("operation=dashboard.consistency event=population_mismatch reportType={} metricIndex={} openFindings={} metricTotal={}",
                        reportType, index, openFindings, total);
            }
        }
    }
}
