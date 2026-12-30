package com.company.vapt.ingestion.repository;

import com.company.vapt.ingestion.domain.StageStatus;
import com.company.vapt.ingestion.entity.ImportBatchStage;
import com.company.vapt.report.domain.ReportType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.sql.Connection;
import java.sql.PreparedStatement;

/** Persists a stage timeline beside its report-specific import batch. */
@Repository
public class ImportBatchStageRepository {
    private final JdbcTemplate jdbc;
    public ImportBatchStageRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public ImportBatchStage save(ImportBatchStage stage) {
        String table = locateBatchTable(stage.getBatchId());
        String stageTable = table.replace("_batch", "_batch_stage");
        // A stale import may replay an earlier phase. Keep one current timeline row
        // per stage instead of failing on the batch/stage uniqueness constraint.
        jdbc.update("delete from " + stageTable + " where batch_id=? and stage=?", stage.getBatchId(), stage.getStage());
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update((Connection con) -> {
            // PostgreSQL may return every inserted column for RETURN_GENERATED_KEYS when no column is specified.
            // KeyHolder.getKey() requires exactly one column, so explicitly request the identity column.
            PreparedStatement ps = con.prepareStatement("insert into " + stageTable + " (batch_id,stage,status,duration_ms,started_at,completed_at,details) values (?,?,?,?,?,?,?)", new String[]{"id"});
            ps.setObject(1, stage.getBatchId()); ps.setString(2, stage.getStage()); ps.setString(3, stage.getStatus().name());
            ps.setLong(4, stage.getDurationMs()); ps.setTimestamp(5, Timestamp.from(stage.getStartedAt()));
            ps.setTimestamp(6, Timestamp.from(stage.getCompletedAt())); ps.setString(7, stage.getDetails());
            return ps;
        }, keys);
        Long id = keys.getKey() == null ? null : keys.getKey().longValue();
        return new ImportBatchStage(id, stage.getBatchId(), stage.getStage(), stage.getStatus(), stage.getDurationMs(), stage.getStartedAt(), stage.getCompletedAt(), stage.getDetails());
    }
    public ImportBatchStage saveAndFlush(ImportBatchStage stage) { return save(stage); }
    public void deleteAll(List<ImportBatchStage> stages) {
        for (ImportBatchStage stage : stages) {
            String table = locateBatchTable(stage.getBatchId()).replace("_batch", "_batch_stage");
            if (stage.getId() != null) jdbc.update("delete from " + table + " where id=?", stage.getId());
        }
    }

    public Optional<ImportBatchStage> findByBatchIdAndStage(UUID batchId, String stage) {
        String batchTable = locateBatchTable(batchId);
        String stageTable = batchTable.replace("_batch", "_batch_stage");
        List<ImportBatchStage> rows = jdbc.query("select * from " + stageTable + " where batch_id=? and stage=?", (rs,n) ->
                new ImportBatchStage(rs.getLong("id"), batchId, rs.getString("stage"), StageStatus.valueOf(rs.getString("status")),
                        rs.getLong("duration_ms"), rs.getTimestamp("started_at").toInstant(), rs.getTimestamp("completed_at").toInstant(), rs.getString("details")), batchId, stage);
        return rows.stream().findFirst();
    }

    public List<ImportBatchStage> findByBatchIdOrderByIdAsc(UUID batchId) { return findStages(batchId, "id"); }
    public List<ImportBatchStage> findByBatchIdOrderByStartedAtAsc(UUID batchId) { return findStages(batchId, "started_at"); }

    private List<ImportBatchStage> findStages(UUID batchId, String order) {
        String table = locateBatchTable(batchId).replace("_batch", "_batch_stage");
        return jdbc.query("select * from " + table + " where batch_id=? order by " + order + " asc", (rs,n) ->
                new ImportBatchStage(rs.getLong("id"), batchId, rs.getString("stage"), StageStatus.valueOf(rs.getString("status")),
                        rs.getLong("duration_ms"), rs.getTimestamp("started_at").toInstant(), rs.getTimestamp("completed_at").toInstant(), rs.getString("details")), batchId);
    }

    private String locateBatchTable(UUID batchId) {
        for (ReportType type : ReportType.values()) {
            String table = "import_" + type.name() + "_batch";
            Boolean found = jdbc.queryForObject("select exists(select 1 from " + table + " where id=?)", Boolean.class, batchId);
            if (Boolean.TRUE.equals(found)) return table;
        }
        throw new IllegalArgumentException("Unknown report import batch: " + batchId);
    }
}
