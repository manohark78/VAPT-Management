package com.company.vapt.ingestion.repository;

import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.entity.ReportSection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/** Report-scoped import batch persistence. Table identifiers are selected only from ReportType. */
@Repository
public class ImportBatchRepository {
    private final JdbcTemplate jdbc;
    private final tools.jackson.databind.ObjectMapper json = JsonMapper.builder().build();

    public ImportBatchRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public ImportBatch save(ImportBatch batch) {
        ReportType type = ReportType.valueOf(batch.getReportSection().getId());
        String table = table(type);
        SourceFile file = batch.getSourceFile();
        Long expected = batch.getVersionNumber();
        String sql = "update " + table + " set file_name=?, stored_path=?, file_hash=?, hash_lock=?, file_size=?, status=?, stage=?, heartbeat_at=?, rows_done=?, total_rows=?, accepted_rows=?, rejected_rows=?, complete_snapshot=?, is_active=?, active_lock=?, version_number=?, error_message=?, error_details=?, diagnostics=?, uploaded_by=?, created_at=?, started_at=?, completed_at=?, report_date=? where id=?";
        long next = expected == null ? 0L : expected + 1;
        Object[] args = values(batch, file, next);
        if (expected != null) {
            Object[] params = java.util.Arrays.copyOf(args, args.length + 1);
            params[args.length] = expected;
            if (jdbc.update(sql + " and version_number=?", params) != 1)
                throw new com.company.vapt.common.exception.ConflictException("IMPORT_CHANGED", "The import changed. Reload its status.");
        } else {
            jdbc.update("insert into " + table + " (file_name,stored_path,file_hash,hash_lock,file_size,status,stage,heartbeat_at,rows_done,total_rows,accepted_rows,rejected_rows,complete_snapshot,is_active,active_lock,version_number,error_message,error_details,diagnostics,uploaded_by,created_at,started_at,completed_at,report_date,id) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", args);
        }
        batch.setVersionNumber(next);
        return batch;
    }

    public void indexRun(UUID run, ImportBatch batch) {
        jdbc.update("insert into report_run_index(run_id,batch_id,section_id) values (?,?,?) on conflict do nothing",
                run, batch.getId(), batch.getReportSection().getId());
    }

    public Optional<ImportBatch> findRunBatch(UUID run) {
        return jdbc.query("select section_id,batch_id from report_run_index where run_id=?",
                (rs,n) -> new Object[]{ReportType.valueOf(rs.getString(1)),rs.getObject(2,UUID.class)},run)
                .stream().findFirst().flatMap(row -> jdbc.query("select * from " + table((ReportType)row[0])
                        + " where id=?",mapper((ReportType)row[0]),row[1]).stream().findFirst());
    }

    public ImportBatch saveAndFlush(ImportBatch batch) { return save(batch); }
    public ImportBatch getReferenceById(UUID id) {
        return findById(id).orElseThrow(() -> new IllegalArgumentException("Unknown report import batch: " + id));
    }
    public boolean existsById(UUID id) { return findById(id).isPresent(); }
    public long count() {
        long total = 0;
        for (ReportType type : ReportType.values()) total += jdbc.queryForObject("select count(*) from " + table(type), Long.class);
        return total;
    }
    public List<ImportBatch> findAll() {
        List<ImportBatch> all = new ArrayList<>();
        for (ReportType type : ReportType.values())
            all.addAll(jdbc.query("select * from " + table(type) + " order by created_at desc", mapper(type)));
        return all;
    }
    public void deleteById(UUID id) {
        for (ReportType type : ReportType.values()) {
            String table = table(type);
            Boolean found = jdbc.queryForObject("select exists(select 1 from " + table + " where id=?)", Boolean.class, id);
            if (Boolean.TRUE.equals(found)) { jdbc.update("delete from " + table + " where id=?", id); return; }
        }
    }

    public Optional<ImportBatch> findByReportTypeAndActiveTrue(String reportType) {
        return jdbc.query("select * from " + table(ReportType.valueOf(reportType)) + " where is_active=true order by created_at desc", mapper(ReportType.valueOf(reportType))).stream().findFirst();
    }

    public Page<ImportBatch> findByReportTypeOrderByCreatedAtDesc(String reportType, Pageable page) {
        return page(reportType, null, false, page);
    }

    public Page<ImportBatch> findByReportTypeAndStatusOrderByCreatedAtDesc(String reportType, ImportStatus status, Pageable page) {
        return page(reportType, status, false, page);
    }

    public Page<ImportBatch> findByReportTypeAndStatusAndCompleteSnapshotOrderByCreatedAtDesc(
            String reportType, ImportStatus status, boolean completeOnly, Pageable page) {
        return page(reportType, status, completeOnly, page);
    }

    public List<ImportBatch> findByReportTypeAndStatusOrderByCreatedAtAsc(String reportType, ImportStatus status) {
        ReportType type = ReportType.valueOf(reportType);
        return jdbc.query("select * from " + table(type) + " where status=? order by created_at asc", mapper(type), status.name());
    }

    public List<ImportBatch> findByReportTypeAndStatusOrderByReportDateAsc(String reportType, ImportStatus status) {
        ReportType type = ReportType.valueOf(reportType);
        return jdbc.query("select * from " + table(type)
                + " where status=? order by report_date asc, completed_at asc, id asc", mapper(type), status.name());
    }

    public boolean existsByReportTypeAndStatus(String reportType, ImportStatus status) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + table(ReportType.valueOf(reportType)) + " where status=?)", Boolean.class, status.name()));
    }

    /** Most recent committed report date; used to prevent applying an unreplayed historical snapshot. */
    public Optional<LocalDate> findLatestCommittedReportDate(String reportType) {
        ReportType type = ReportType.valueOf(reportType);
        return jdbc.query("select report_date from " + table(type)
                        + " where status=? and report_date is not null order by report_date desc, completed_at desc, id desc limit 1",
                rs -> rs.next() ? Optional.of(rs.getObject(1, LocalDate.class)) : Optional.empty(), ImportStatus.COMMITTED.name());
    }


    public boolean existsCompleteReportDate(String reportType, LocalDate reportDate) {
        ReportType type = ReportType.valueOf(reportType);
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + table(type)
                + " where complete_snapshot=true and report_date=? and status not in ('FAILED','CANCELLED','ROLLED_BACK'))", Boolean.class, reportDate));
    }

    public List<ImportBatch> findStagedPartialsByReportDate(String reportType, LocalDate reportDate) {
        ReportType type = ReportType.valueOf(reportType);
        return jdbc.query("select * from " + table(type)
                        + " where report_date=? and complete_snapshot=false and status='STAGED_PARTIAL' order by created_at asc,id asc",
                mapper(type), reportDate);
    }

    /** Uploads that have not reached a terminal status block another upload for the same report type. */
    private static final String IN_PROGRESS =
            "status in ('RECEIVED','VALIDATING','STAGING','REVIEW_REQUIRED','ENRICHING','RECONCILING')";

    /** Only canonical report identifiers enter this SQL. A held report must not block unrelated queued exports. */
    public static String busyReportTypesSql() {
        return java.util.Arrays.stream(ReportType.values())
                .map(type -> "select '" + type.name() + "' where exists(select 1 from " + table(type)
                        + " where " + IN_PROGRESS + ")")
                .collect(java.util.stream.Collectors.joining(" union all "));
    }

    public Optional<ImportBatch> findInProgressBatch(String reportType) {
        ReportType type = ReportType.valueOf(reportType);
        return jdbc.query("select * from " + table(type)
                        + " where " + IN_PROGRESS
                        + " order by created_at desc limit 1",
                mapper(type)).stream().findFirst();
    }

    /** Atomically claims one durable queued batch. Competing app instances cannot claim the same row. */
    @org.springframework.transaction.annotation.Transactional
    public Optional<ImportBatch> claimNextReceivedBatch(String reportType) {
        ReportType type = ReportType.valueOf(reportType);
        String table = table(type);
        List<UUID> ids = jdbc.query("select id from " + table + " where status='RECEIVED' order by created_at asc,id asc limit 1 for update skip locked",
                (rs, row) -> rs.getObject(1, UUID.class));
        if (ids.isEmpty()) return Optional.empty();
        int claimed = jdbc.update("update " + table + " set status='VALIDATING',stage='VALIDATING',started_at=coalesce(started_at,?),heartbeat_at=?,version_number=version_number+1 where id=? and status='RECEIVED'",
                Timestamp.from(Instant.now()), Timestamp.from(Instant.now()), ids.get(0));
        return claimed == 1 ? findById(ids.get(0)) : Optional.empty();
    }

    /** Requeues interrupted parse/stage/enrichment work. Those phases are idempotently replayed from the retained source file. */
    @org.springframework.transaction.annotation.Transactional
    public int requeueStaleBatches(Instant cutoff) {
        int changed = 0;
        for (ReportType type : ReportType.values()) {
            var ids=jdbc.query("select id from "+table(type)+" where status in ('VALIDATING','STAGING','ENRICHING') "+
                    "and error_details is distinct from 'snapshot-review-approved' and coalesce(heartbeat_at,started_at,created_at)<? for update skip locked",
                    (rs,n)->rs.getObject(1,UUID.class),Timestamp.from(cutoff));
            for(UUID id:ids) {
                jdbc.update("delete from "+table(type)+"_stage where batch_id=?",id);
                jdbc.update("delete from "+type.name()+"_stage where batch_id=?",id);
                clearLineage(type, id);
                jdbc.update("delete from report_run_index where batch_id=?",id);
                changed+=jdbc.update("update "+table(type)+" set status='RECEIVED',stage='RECEIVED',started_at=null,completed_at=null,"+
                        "heartbeat_at=current_timestamp,rows_done=0,total_rows=0,accepted_rows=0,rejected_rows=0,error_message=null,"+
                        "error_details=null,diagnostics=(coalesce(diagnostics,'{}')::jsonb - 'enrichmentRuns' - 'snapshotReview' - 'snapshotReviewDecision')::text,"+
                        "version_number=version_number+1 where id=?",id);
            }
        }
        return changed;
    }

    /** Claims a stale reconciliation whose durable chunk cursor can be resumed. */
    public Optional<ImportBatch> findStaleReconciliation(Instant cutoff) {
        for (ReportType type : ReportType.values()) {
            List<ImportBatch> found = jdbc.query("select * from " + table(type)
                    + " where status='RECONCILING' and error_message is null and (error_details='resume-requested' or coalesce(heartbeat_at,started_at,created_at)<?) order by created_at asc limit 1",
                    mapper(type), Timestamp.from(cutoff));
            if (!found.isEmpty()) return Optional.of(found.getFirst());
        }
        return Optional.empty();
    }

    public boolean canRollBack(ImportBatch batch) {
        return batch.isActive() && Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from report_publication where section_id=? and published_id=? and candidate_id is null)",
                Boolean.class, batch.getReportSection().getId(), batch.getId()));
    }

    public boolean hasOlderPartial(String section, LocalDate date) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from "+table(ReportType.valueOf(section))+
                " where status='STAGED_PARTIAL' and report_date<?)", Boolean.class,date));
    }

    public void clearLineage(ImportBatch batch) {
        clearLineage(ReportType.valueOf(batch.getReportSection().getId()), batch.getId());
    }

    private void clearLineage(ReportType type, UUID batchId) {
        jdbc.update("delete from "+type.name()+"_enrichment_lineage_rows where batch_id=?",batchId);
        jdbc.update("delete from "+type.name()+"_enrichment_links where batch_id=?",batchId);
    }

    public void reactivate(String section,UUID id) {
        if (jdbc.update("update "+table(ReportType.valueOf(section))+
                " set is_active=true,active_lock=?,version_number=version_number+1 where id=? and status='COMMITTED'",section,id)!=1)
            throw new IllegalStateException("Previous report unavailable");
    }

    public Optional<ImportBatch> findApprovedSnapshotReview() {
        for (ReportType type : ReportType.values()) {
            List<ImportBatch> found = jdbc.query("select * from " + table(type)
                    + " where status='ENRICHING' and error_details='snapshot-review-approved' order by created_at asc limit 1",
                    mapper(type));
            if (!found.isEmpty()) return Optional.of(found.getFirst());
        }
        return Optional.empty();
    }

    /** Most recent terminal batch within the polling window, used to avoid missing fast completions. */
    public Optional<ImportBatch> findRecentlyFinishedBatch(String reportType, Instant since) {
        ReportType type = ReportType.valueOf(reportType);
        return jdbc.query("select * from " + table(type)
                        + " where status in ('COMMITTED','FAILED','CANCELLED','STAGED_PARTIAL','ROLLED_BACK') and completed_at>=?"
                        + " order by completed_at desc,id desc limit 1",
                mapper(type), Timestamp.from(since)).stream().findFirst();
    }

    public Optional<ImportBatch> findDtoById(UUID id) { return findById(id); }

    public Optional<ImportBatch> findById(UUID id) {
        if (id == null) return Optional.empty();
        for (ReportType type : ReportType.values()) {
            List<ImportBatch> found = jdbc.query("select * from " + table(type) + " where id=?", mapper(type), id);
            if (!found.isEmpty()) return Optional.of(found.get(0));
        }
        return Optional.empty();
    }

    /** Merges non-row diagnostic metadata without replacing MIME or enrichment summaries. */
    @SuppressWarnings("unchecked")
    public void mergeDiagnostics(UUID id, Map<String, ?> additions) {
        ImportBatch batch = findById(id).orElseThrow(() -> new IllegalArgumentException("Unknown report import batch: " + id));
        ReportType type = ReportType.valueOf(batch.getReportSection().getId());
        Map<String,Object> root;
        try {
            String current = batch.getDiagnostics();
            root = current == null || current.isBlank() ? new java.util.LinkedHashMap<>()
                    : json.readValue(current, json.getTypeFactory().constructMapType(Map.class,String.class,Object.class));
        } catch (Exception invalid) {
            root = new java.util.LinkedHashMap<>();
            root.put("previousDiagnostics", batch.getDiagnostics());
        }
        for (Map.Entry<String,?> entry : additions.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if ("rowOutcomes".equals(key) && value instanceof Map<?,?> incoming) {
                Object old = root.get(key);
                Map<String,Object> outcomes = old instanceof Map<?,?> existing ? (Map<String,Object>) existing : new java.util.LinkedHashMap<>();
                incoming.forEach((row,outcome)->outcomes.put(String.valueOf(row),outcome));
                root.put(key,outcomes);
            } else root.put(key,value);
        }
        try {
            jdbc.update("update " + table(type) + " set diagnostics=?,heartbeat_at=current_timestamp where id=?", json.writeValueAsString(root), id);
        } catch (Exception failure) {
            throw new IllegalStateException("Could not persist report batch diagnostics",failure);
        }
    }

    public boolean existsByIdAndReportType(UUID id, String reportType) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + table(ReportType.valueOf(reportType)) + " where id=?)", Boolean.class, id));
    }

    public Optional<ImportBatch> lockById(UUID id) {
        for (ReportType type : ReportType.values()) {
            List<ImportBatch> found = jdbc.query("select * from " + table(type) + " where id=? for update", mapper(type), id);
            if (!found.isEmpty()) return Optional.of(found.get(0));
        }
        return Optional.empty();
    }

    /** Serializes report commits using the existing per-report batch rows as the lock surface. */
    public void lockReportBatches(String reportType) {
        ReportType type = ReportType.valueOf(reportType);
        jdbc.query("select id from " + table(type) + " order by id for update", (rs, row) -> rs.getObject(1));
    }

    public int deactivateActiveBatchForSection(String reportType) {
        return jdbc.update("update " + table(ReportType.valueOf(reportType)) + " set is_active=false, active_lock=null where is_active=true");
    }

    private Page<ImportBatch> page(String reportType, ImportStatus status, boolean completeOnly, Pageable page) {
        ReportType type = ReportType.valueOf(reportType);
        List<String> conditions = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (status != null) { conditions.add("status=?"); args.add(status.name()); }
        if (completeOnly) conditions.add("complete_snapshot=true");
        String where = conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions);
        args.add(page.getPageSize()); args.add(page.getOffset());
        List<ImportBatch> items = jdbc.query("select * from " + table(type) + where
                + " order by report_date desc nulls last, created_at desc, id desc limit ? offset ?",
                mapper(type), args.toArray());
        long total = jdbc.queryForObject("select count(*) from " + table(type) + where, Long.class, argsForCount(status));
        return new PageImpl<>(items, page, total);
    }

    private static Object[] argsForCount(ImportStatus status) {
        if (status != null) return new Object[]{status.name()};
        return new Object[]{};
    }

    private static String table(ReportType type) { return "import_" + type.name() + "_batch"; }
    private static Object[] values(ImportBatch b, SourceFile f, long nextVersion) {
        return new Object[]{f.getOriginalFilename(), f.getStoragePath(), f.getSha256Checksum(),
                (b.getStatus() == ImportStatus.ROLLED_BACK || b.getStatus() == ImportStatus.FAILED || b.getStatus() == ImportStatus.CANCELLED) ? null : f.getSha256Checksum(),
                f.getFileSizeBytes(), b.getStatus().name(), b.getStatus().name(), Timestamp.from(Instant.now()),
                b.getRowsDone(), b.getTotalRows(),
                b.getAcceptedRows(), b.getRejectedRows(), b.isCompleteSnapshot(), b.isActive(),
                b.isActive() ? b.getReportSection().getId() : null, nextVersion,
                b.getErrorMessage(), b.getErrorDetails(), b.getDiagnostics(), f.getUploadedBy(), Timestamp.from(b.getCreatedAt()),
                timestamp(b.getStartedAt()), timestamp(b.getCompletedAt()), b.getReportDate(), b.getId()};
    }
    private static Timestamp timestamp(Instant v) { return v == null ? null : Timestamp.from(v); }

    private static RowMapper<ImportBatch> mapper(ReportType type) {
        return (rs, row) -> {
            UUID id = rs.getObject("id", UUID.class);
            String filename = rs.getString("file_name");
            String path = rs.getString("stored_path");
            String ext = filename != null && filename.lastIndexOf('.') >= 0 ? filename.substring(filename.lastIndexOf('.') + 1) : "";
            String mime = extractDetectedContentType(rs.getString("diagnostics"));
            if (mime == null) mime = java.net.URLConnection.guessContentTypeFromName(filename);
            if (mime == null) mime = "application/octet-stream";
            String uploadedBy = rs.getString("uploaded_by");
            SourceFile file = new SourceFile(id, filename, path, rs.getLong("file_size"), mime, ext,
                    rs.getString("file_hash"), uploadedBy);
            ReconciliationType reconciliation = type == ReportType.appsec_findings_pt ? ReconciliationType.FINDING_ID_BASED : ReconciliationType.UID_BASED;
            ReportSection section = new ReportSection(type.name(), type.name(), null, reconciliation, true);
            return ImportBatch.restore(id, section, file, ImportStatus.valueOf(rs.getString("status")),
                    rs.getLong("version_number"), rs.getBoolean("is_active"), rs.getBoolean("complete_snapshot"),
                    rs.getInt("total_rows"), rs.getLong("rows_done"), rs.getInt("accepted_rows"), rs.getInt("rejected_rows"),
                    rs.getString("error_message"), rs.getString("error_details"), rs.getString("diagnostics"), instant(rs, "created_at"),
                    instant(rs, "started_at"), instant(rs, "completed_at"), rs.getObject("report_date", java.time.LocalDate.class));
        };
    }
    private static Instant instant(ResultSet rs, String col) throws SQLException { Timestamp t = rs.getTimestamp(col); return t == null ? null : t.toInstant(); }

    private static String extractDetectedContentType(String diagnostics) {
        if (diagnostics == null) return null;
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\\"detectedContentType\\\"\\s*:\\s*\\\"([A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+)\\\"").matcher(diagnostics);
        return matcher.find() ? matcher.group(1) : null;
    }
}
