package com.company.vapt.finding.service;

import com.company.vapt.report.domain.ReportType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Archives historical snapshot lineage rows while keeping the active finding state intact. */
@Service
public class FindingArchivalService {
    private static final Logger log = LoggerFactory.getLogger(FindingArchivalService.class);
    private static final List<String> ARCHIVABLE_TABLES = List.of("reconciliation", "finding_change", "batch_presence");

    private final JdbcTemplate jdbc;
    @Value("${vapt.archival.enabled:true}")
    private boolean enabled = true;
    @Value("${vapt.archival.retention-days:365}")
    private int retentionDays = 365;

    public FindingArchivalService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Archives event, change, and presence rows belonging to completed batches past retention. */
    @Scheduled(cron = "${vapt.archival.cron:0 15 2 1 * *}")
    @Transactional
    public ArchivalResult archiveOldSnapshots() {
        if (!enabled) return new ArchivalResult(Instant.now(), 0, Map.of(), true);
        Instant cutoff = Instant.now().minus(Math.max(1, retentionDays), ChronoUnit.DAYS);
        Timestamp cutoffTimestamp = Timestamp.from(cutoff);
        Map<String, Long> movedByTable = new LinkedHashMap<>();
        long total = 0;
        for (ReportType type : ReportType.values()) {
            String prefix = type.name();
            String batches = "import_" + prefix + "_batch";
            boolean refresh = false;
            for (String tableType : ARCHIVABLE_TABLES) {
                String table = prefix + "_" + tableType;
                String archive = table + "_archive";
                String batchPredicate = "batch_id in (select id from " + batches
                        + " where completed_at is not null and completed_at < ?)";
                // Use a correlated anti-join: reopen_event_id is nullable, so NOT IN can
                // evaluate to UNKNOWN for every row when the RCA table contains any NULL.
                String protectedRows = "reconciliation".equals(tableType)
                        ? " and source_rows.event_type<>'REOPENED' and not exists (select 1 from " + prefix + "_rca rca"
                                + " where rca.reopen_event_id = source_rows.id)" : "";
                String protectedRowsForDelete = "reconciliation".equals(tableType)
                        ? " and event_type<>'REOPENED' and not exists (select 1 from " + prefix + "_rca rca"
                                + " where rca.reopen_event_id = " + table + ".id)" : "";
                // Statement triggers also fire on empty INSERT/DELETE. Keep idle archive runs
                // from discarding all read models until the next publication.
                if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from " + table
                        + " source_rows where " + batchPredicate + protectedRows + ")", Boolean.class, cutoffTimestamp))) {
                    movedByTable.put(table, 0L);
                    continue;
                }
                int moved = jdbc.update("insert into " + archive + " select source_rows.*, current_timestamp from "
                        + table + " source_rows where " + batchPredicate + protectedRows, cutoffTimestamp);
                jdbc.update("delete from " + table + " where " + batchPredicate + protectedRowsForDelete, cutoffTimestamp);
                movedByTable.put(table, (long) moved);
                total += moved;
                refresh |= !tableType.equals("finding_change");
            }
            if (refresh) jdbc.queryForList("select refresh_dashboard_models(?)",prefix);
        }
        log.info("operation=finding.archival event=completed status=SUCCESS cutoff={} retentionDays={} rowsArchived={} tables={}",
                cutoff, Math.max(1, retentionDays), total, movedByTable);
        return new ArchivalResult(cutoff, total, Map.copyOf(movedByTable), false);
    }

    /** Returns a bounded page of archived rows for administrator review. */
    @Transactional(readOnly = true)
    public ArchivedPage readArchive(String reportType, String dataType, int page, int requestedSize) {
        ReportType type = ReportType.valueOf(reportType);
        if (!ARCHIVABLE_TABLES.contains(dataType)) throw new IllegalArgumentException("Unsupported archive data type");
        String table = type.name() + "_" + dataType + "_archive";
        int size = Math.max(1, Math.min(200, requestedSize));
        int pageNumber = Math.max(0, page);
        long total = jdbc.queryForObject("select count(*) from " + table, Long.class);
        List<Map<String, Object>> content = jdbc.query("select * from " + table
                + " order by archived_at desc limit ? offset ?", ps -> {
                    ps.setInt(1, size);
                    ps.setLong(2, (long) pageNumber * size);
                }, (rs, row) -> {
                    ResultSetMetaData metadata = rs.getMetaData();
                    Map<String, Object> values = new LinkedHashMap<>();
                    for (int column = 1; column <= metadata.getColumnCount(); column++)
                        values.put(metadata.getColumnLabel(column).toLowerCase(), rs.getObject(column));
                    return values;
                });
        int pages = total == 0 ? 0 : (int) Math.ceil((double) total / size);
        return new ArchivedPage(type.name(), dataType, content, pageNumber, size, total, pages,
                pages == 0 || pageNumber + 1 >= pages);
    }

    public record ArchivalResult(Instant cutoff, long rowsArchived, Map<String, Long> rowsByTable,
            boolean disabled) { }
    public record ArchivedPage(String reportType, String dataType, List<Map<String, Object>> content,
            int pageNumber, int pageSize, long totalElements, int totalPages, boolean last) { }
}
