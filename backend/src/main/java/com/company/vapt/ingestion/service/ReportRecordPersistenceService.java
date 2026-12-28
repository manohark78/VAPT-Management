package com.company.vapt.ingestion.service;

import com.company.vapt.common.database.PostgresBulkCopy;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.repository.ReportImportRecordRepository;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.report.domain.ReportType;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Collection;
import java.util.UUID;

/** Writes bounded groups of validated source rows without holding a transaction for the full import. */
@Service
public class ReportRecordPersistenceService {

    private final ImportBatchRepository batchRepository;
    private final JdbcTemplate jdbc;
    private final ReportImportRecordRepository recordRepository;
    private final org.springframework.transaction.support.TransactionTemplate transactions;
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    public ReportRecordPersistenceService(ImportBatchRepository batchRepository, JdbcTemplate jdbc,
                                          ReportImportRecordRepository recordRepository,
                                          org.springframework.transaction.support.TransactionTemplate transactions) {
        this.transactions = transactions;
        this.batchRepository = batchRepository;
        this.jdbc = jdbc;
        this.recordRepository = recordRepository;
    }

    @Transactional
    public ChunkWriteStats saveChunk(UUID batchId, List<SourceRow> rows) {
        ImportBatch batch = batchRepository.lockById(batchId).orElseThrow();
        if (batch.getStatus()==com.company.vapt.ingestion.domain.ImportStatus.CANCELLED)
            throw new IllegalStateException("Import cancelled");
        ReportType type = ReportType.valueOf(batch.getReportSection().getId());
        String table = type.name() + "_stage";
        String identityColumn = type.getStageIdentityColumn();
        String target = table + " (id,batch_id,source_row_number," + identityColumn
                + ",targets,display_name,risk_rating,primary_owner,title,source_values)";
        List<Object[]> arguments = new java.util.ArrayList<>(rows.size());
        long prepareStarted = System.nanoTime();
        for (SourceRow row : rows) {
            Map<String,String> fields = row.fields();
            arguments.add(new Object[]{com.company.vapt.ingestion.entity.ReportImportRecord.sourceId(batchId,row.rowNumber()),
                    batchId, row.rowNumber(), blankToNull(row.identity()), value(fields,"Targets"),
                    value(fields,"Display Name"), value(fields,"Risk Rating"), value(fields,"Primary Owner"),
                    value(fields,"Title"), json(fields)});
        }
        long rowPreparationNanos = System.nanoTime() - prepareStarted;
        long jdbcStarted = System.nanoTime();
        PostgresBulkCopy.write(jdbc, target, arguments, java.util.function.Function.identity());
        long jdbcBatchNanos = System.nanoTime() - jdbcStarted;
        return new ChunkWriteStats(rows.size(), rowPreparationNanos, jdbcBatchNanos);
    }

    @Transactional(readOnly = true)
    public boolean appSecIdentityAlreadyExists(UUID batchId, Collection<String> identities) {
        return !identities.isEmpty() && recordRepository.existsByImportBatchIdAndSourceIdentityIn(batchId, identities);
    }

    @Transactional
    public void deleteBatchRows(UUID batchId) {
        recordRepository.deleteAllForBatch(batchId);
    }

    @Transactional
    public int scrubDuplicateRows(UUID batchId) {
        return recordRepository.scrubDuplicateSourceValues(batchId);
    }

    /**
     * Adds prior partial uploads to the final batch in bounded writes. Identities in the final
     * file win; across partial files the earliest occurrence wins, while duplicates inside a
     * single source file are retained so the normal DUPLICATE_UID handling remains unchanged.
     */
    public int appendPartialBatches(UUID targetBatchId, List<UUID> partialBatchIds) {
        return appendPartialBatches(targetBatchId, partialBatchIds, ignored -> { });
    }

    public int appendPartialBatches(UUID targetBatchId, List<UUID> partialBatchIds,
                                    java.util.function.IntConsumer progressCallback) {
        if (partialBatchIds.isEmpty()) return 0;
        java.util.Set<String> identities = recordRepository.findNonNullSourceIdentities(targetBatchId);
        int[] nextRow = {recordRepository.maxSourceRowNumber(targetBatchId)};
        int[] appended = {0};
        List<SourceRow> chunk = new java.util.ArrayList<>(1000);
        for (UUID partialBatchId : partialBatchIds) {
            java.util.Set<String> thisBatchIdentities = new java.util.HashSet<>();
            int afterRow = 0;
            while (true) {
                List<com.company.vapt.ingestion.entity.ReportImportRecord> sourceRows = recordRepository
                        .findByImportBatchIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                                partialBatchId, afterRow, org.springframework.data.domain.PageRequest.of(0, 1000));
                if (sourceRows.isEmpty()) break;
                for (var row : sourceRows) {
                    afterRow = row.getSourceRowNumber();
                    String identity = row.getSourceIdentity();
                    if (identity != null && identities.contains(identity)) continue;
                    if (identity != null) thisBatchIdentities.add(identity);
                    chunk.add(new SourceRow(++nextRow[0], identity, decodeFields(row.getSourceValues())));
                    if (chunk.size() == 1000) {
                        transactions.executeWithoutResult(status -> saveChunk(targetBatchId, List.copyOf(chunk)));
                        appended[0] += chunk.size();
                        chunk.clear();
                        progressCallback.accept(appended[0]);
                    }
                }
            }
            identities.addAll(thisBatchIdentities);
        }
        if (!chunk.isEmpty()) {
            transactions.executeWithoutResult(status -> saveChunk(targetBatchId, List.copyOf(chunk)));
            appended[0] += chunk.size();
            progressCallback.accept(appended[0]);
        }
        return appended[0];
    }

    private Map<String,String> decodeFields(String sourceValues) {
        try {
            return objectMapper.readValue(sourceValues,
                    new tools.jackson.core.type.TypeReference<Map<String,String>>() {});
        } catch (tools.jackson.core.JacksonException e) {
            throw new IllegalStateException("Could not read staged report row during multi-part merge", e);
        }
    }

    private static String value(Map<String,String> fields,String name) {
        return blankToNull(fields.get(name));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private String json(Map<String, String> fields) {
        try {
            return objectMapper.writeValueAsString(fields);
        } catch (tools.jackson.core.JacksonException e) {
            throw new IllegalStateException("Could not serialize validated report row", e);
        }
    }

    public record SourceRow(int rowNumber, String identity, Map<String, String> fields) { }
    public record ChunkWriteStats(int rows, long rowPreparationNanos, long jdbcBatchNanos) { }
}

