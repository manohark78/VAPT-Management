package com.company.vapt.ingestion.repository;

import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.ReportImportRecord;
import com.company.vapt.report.domain.ReportType;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads report-specific staging rows; partial snapshots remain here until a complete upload consumes them. */
@Repository
public class ReportImportRecordRepository {
    private final JdbcTemplate jdbc;
    private final ImportBatchRepository batches;

    public ReportImportRecordRepository(JdbcTemplate jdbc, ImportBatchRepository batches) {
        this.jdbc = jdbc;
        this.batches = batches;
    }

    public long countByImportBatchId(UUID batchId) {
        ReportType type = reportType(batchId);
        return jdbc.queryForObject("select count(*) from " + stage(type) + " where batch_id=?", Long.class, batchId);
    }

    public List<ReportImportRecord> findByImportBatchIdOrderBySourceRowNumber(UUID batchId) {
        ImportBatch batch = batch(batchId);
        ReportType type = reportType(batch);
        return jdbc.query("select * from " + stage(type) + " where batch_id=? order by source_row_number",
                (rs, n) -> map(rs, batch), batchId);
    }

    public int maxSourceRowNumber(UUID batchId) {
        ReportType type = reportType(batchId);
        Integer max = jdbc.queryForObject("select coalesce(max(source_row_number),0) from " + stage(type) + " where batch_id=?", Integer.class, batchId);
        return max == null ? 0 : max;
    }

    public java.util.Set<String> findNonNullSourceIdentities(UUID batchId) {
        ReportType type = reportType(batchId);
        String identity = type.getStageIdentityColumn();
        return new java.util.HashSet<>(jdbc.query("select distinct " + identity + " from " + stage(type)
                + " where batch_id=? and " + identity + " is not null", (rs,n) -> rs.getString(1), batchId));
    }

    public List<ReportImportRecord> findByImportBatchIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
            UUID batchId, int sourceRowNumber, Pageable page) {
        ImportBatch batch = batch(batchId);
        ReportType type = reportType(batch);
        String sql = "select * from " + stage(type) + " where batch_id=? and source_row_number>? order by source_row_number";
        if (page.isPaged()) sql += " limit ? offset ?";
        return page.isPaged()
                ? jdbc.query(sql, (rs, n) -> map(rs, batch), batchId, sourceRowNumber, page.getPageSize(), page.getOffset())
                : jdbc.query(sql, (rs, n) -> map(rs, batch), batchId, sourceRowNumber);
    }

    public List<Object[]> countIdentities(UUID batchId, Collection<String> identities) {
        if (identities.isEmpty()) return List.of();
        ReportType type = reportType(batchId);
        String identity = type.getStageIdentityColumn();
        String marks = String.join(",", java.util.Collections.nCopies(identities.size(), "?"));
        return jdbc.query("select " + identity + ",count(*) from " + stage(type) + " where batch_id=? and "
                        + identity + " in (" + marks + ") group by " + identity,
                rs -> {
                    java.util.ArrayList<Object[]> rows = new java.util.ArrayList<>();
                    while (rs.next()) rows.add(new Object[]{rs.getString(1), rs.getLong(2)});
                    return rows;
                }, prepend(batchId, identities));
    }

    /** Returns identities duplicated within this batch; computed once before chunk processing. */
    public java.util.Set<String> findDuplicateIdentities(UUID batchId) {
        ReportType type = reportType(batchId);
        String identity = type.getStageIdentityColumn();
        return new java.util.HashSet<>(jdbc.query("select " + identity + " from " + stage(type)
                        + " where batch_id=? and " + identity + " is not null group by " + identity + " having count(*)>1",
                (rs, n) -> rs.getString(1), batchId));
    }

    public boolean existsByImportBatchIdAndSourceIdentityIn(UUID batchId, Collection<String> identities) {
        if (identities.isEmpty()) return false;
        ReportType type = reportType(batchId);
        String identity = type.getStageIdentityColumn();
        String marks = String.join(",", java.util.Collections.nCopies(identities.size(), "?"));
        String sql = "select exists(select 1 from " + stage(type) + " where batch_id=? and " + identity + " in (" + marks + "))";
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, prepend(batchId, identities)));
    }

    public Optional<ReportImportRecord> findFirstByImportBatchIdAndSourceIdentity(UUID batchId, String identity) {
        ImportBatch batch = batch(batchId);
        ReportType type = reportType(batch);
        String column = type.getStageIdentityColumn();
        return jdbc.query("select * from " + stage(type) + " where batch_id=? and " + column + "=? order by source_row_number limit 1",
                (rs, n) -> map(rs, batch), batchId, identity).stream().findFirst();
    }

    public int deleteAllForBatch(UUID batchId) {
        ReportType type = reportType(batchId);
        return jdbc.update("delete from " + stage(type) + " where batch_id=?", batchId);
    }

    /** Strip duplicate source payloads while retaining row number and identity for DUPLICATE_UID outcomes. */
    public int scrubDuplicateSourceValues(UUID batchId) {
        ReportType type = reportType(batchId);
        String column = type.getStageIdentityColumn();
        String table = stage(type);
        List<String> duplicates = jdbc.queryForList("select " + column + " from " + table
                + " where batch_id=? and " + column + " is not null group by " + column + " having count(*)>1",
                String.class, batchId);
        int updated = 0;
        for (int from = 0; from < duplicates.size(); from += 1000) {
            List<String> group = duplicates.subList(from, Math.min(from + 1000, duplicates.size()));
            String marks = String.join(",", java.util.Collections.nCopies(group.size(), "?"));
            Object[] args = new Object[group.size() + 2];
            args[0] = "{\"_outcome\":\"DUPLICATE_UID\"}";
            args[1] = batchId;
            for (int i = 0; i < group.size(); i++) args[i + 2] = group.get(i);
            updated += jdbc.update("update " + table + " set source_values=? where batch_id=? and "
                    + column + " in (" + marks + ")", args);
        }
        return updated;
    }

    public long count() {
        long total = 0;
        for (ReportType type : ReportType.values()) total += jdbc.queryForObject("select count(*) from " + stage(type), Long.class);
        return total;
    }

    private ReportImportRecord map(ResultSet rs, ImportBatch batch) throws SQLException {
        int row = rs.getInt("source_row_number");
        ReportType type = reportType(batch);
        String identity = rs.getString(type.getStageIdentityColumn());
        return ReportImportRecord.restore(ReportImportRecord.sourceId(batch.getId(), row), batch, row, identity,
                rs.getString("source_values"));
    }

    private ImportBatch batch(UUID batchId) {
        return batches.findById(batchId).orElseThrow(() -> new IllegalStateException("Staged row has no import batch"));
    }

    private static ReportType reportType(ImportBatch batch) {
        return ReportType.valueOf(batch.getReportSection().getId());
    }

    private ReportType reportType(UUID batchId) {
        return batches.findById(batchId).map(batch -> ReportType.valueOf(batch.getReportSection().getId()))
                .orElseThrow(() -> new IllegalArgumentException("Unknown report batch " + batchId));
    }

    private static String stage(ReportType type) { return type.name() + "_stage"; }

    private static Object[] prepend(UUID batchId, Collection<String> values) {
        Object[] result = new Object[values.size() + 1];
        result[0] = batchId;
        int i = 1;
        for (String value : values) result[i++] = value;
        return result;
    }
}
