package com.company.vapt.ingestion.dto.response;

import com.company.vapt.ingestion.entity.ImportBatch;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Small live view of one report import, suitable for frequent polling. */
public record ImportProgressDto(
        UUID batchId,
        String originalFilename,
        LocalDate reportDate,
        String status,
        String currentStage,
        boolean processing,
        String message,
        long rowsProcessed,
        long rowsTotal,
        long resolvedFindings,
        Integer stagePercent,
        Instant startedAt,
        Instant completedAt
) {
    public static ImportProgressDto from(ImportBatch batch, String currentStage, boolean processing,
            String message, long rowsProcessed, long rowsTotal, long resolvedFindings, Integer stagePercent) {
        return new ImportProgressDto(batch.getId(), batch.getSourceFile().getOriginalFilename(), batch.getReportDate(),
                batch.getStatus().name(), currentStage, processing, message, rowsProcessed, rowsTotal,
                resolvedFindings, stagePercent, batch.getStartedAt(), batch.getCompletedAt());
    }
}
