package com.company.vapt.ingestion.dto.response;

import com.company.vapt.report.domain.ReportType;

import com.company.vapt.ingestion.entity.ImportBatch;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.Map;

/**
 * Public DTO for an import batch summary.
 * Does NOT include stage breakdown (see ImportBatchDetailDto).
 * Never exposes physical storage paths.
 */
public record ImportBatchDto(
        UUID id,
        String reportSectionId,
        UUID sourceFileId,
        String originalFilename,
        long fileSizeBytes,
        String contentType,
        String fileExtension,
        String status,
        boolean active,
        boolean rollbackAvailable,
        boolean completeSnapshot,
        int totalRows,
        int acceptedRows,
        int rejectedRows,
        String errorMessage,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        LocalDate reportDate,
        boolean multiPart,
        Map<String, Object> snapshotReview
) {
    public static ImportBatchDto from(ImportBatch entity) {
        return from(entity, false);
    }

    public static ImportBatchDto from(ImportBatch entity, boolean rollbackAvailable) {
        return new ImportBatchDto(
                entity.getId(),
                entity.getReportSection().getId(),
                entity.getSourceFile().getId(),
                entity.getSourceFile().getOriginalFilename(),
                entity.getSourceFile().getFileSizeBytes(),
                entity.getSourceFile().getContentType(),
                entity.getSourceFile().getFileExtension(),
                entity.getStatus().name(),
                entity.isActive(),
                rollbackAvailable,
                entity.isCompleteSnapshot(),
                entity.getTotalRows(),
                entity.getAcceptedRows(),
                entity.getRejectedRows(),
                entity.getErrorMessage(),
                entity.getCreatedAt(),
                entity.getStartedAt(),
                entity.getCompletedAt(),
                entity.getReportDate(),
                isMultiPart(entity.getDiagnostics()),
                snapshotReview(entity.getDiagnostics())
        );
    }

    private static Map<String, Object> snapshotReview(String diagnostics) {
        if (diagnostics == null || diagnostics.isBlank()) return null;
        try {
            var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
            Map<String, Object> root = mapper.readValue(diagnostics,
                    mapper.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
            Object value = root.get("snapshotReview");
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> result = new java.util.LinkedHashMap<>();
                map.forEach((key, item) -> result.put(String.valueOf(key), item));
                return result;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static boolean isMultiPart(String diagnostics) {
        return diagnostics != null && java.util.regex.Pattern
                .compile("\\\"multiPart\\\"\\s*:\\s*true")
                .matcher(diagnostics).find();
    }
}

