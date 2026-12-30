package com.company.vapt.report.dto.response;

import com.company.vapt.report.domain.ReportSectionMetadata;

import java.time.Instant;

/**
 * Public DTO for a canonical report section.
 * Never exposes JPA internals.
 */
public record ReportSectionDto(
        String id,
        String displayName,
        String description,
        String reconciliationType,
        boolean enabled,
        Instant createdAt
) {
    public static ReportSectionDto from(ReportSectionMetadata metadata) {
        return new ReportSectionDto(
                metadata.id().getCode(),
                metadata.displayName(),
                metadata.description(),
                metadata.reconciliationType().name(),
                metadata.enabled(),
                null
        );
    }
}

