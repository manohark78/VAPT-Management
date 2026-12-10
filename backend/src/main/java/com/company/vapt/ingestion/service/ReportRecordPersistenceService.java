package com.company.vapt.ingestion.service;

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
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    public ReportRecordPersistenceService(ImportBatchRepository batchRepository, JdbcTemplate jdbc,
                                          ReportImportRecordRepository recordRepository) {
        this.batchRepository = batchRepository;
        this.jdbc = jdbc;
        this.recordRepository = recordRepository;
    }

    @Transactional
    public ChunkWriteStats saveChunk(UUID batchId, List<SourceRow> rows) {
        ImportBatch batch = batchRepository.getReferenceById(batchId);
        ReportType type = ReportType.valueOf(batch.getReportSection().getId());
        String table = type.name() + "_stage";
        String identityColumn = type.getStageIdentityColumn();
        String insert = "insert into " + table + " (id,batch_id,source_row_number," + identityColumn
                + ",targets,display_name,risk_rating,primary_owner,title,source_values) values (?,?,?,?,?,?,?,?,?,?)";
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
        jdbc.batchUpdate(insert, arguments);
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

