package com.company.vapt.finding.repository;

import com.company.vapt.common.exception.ConflictException;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.report.domain.ReportType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** Only the worker sees candidate rows. Publication and the active pointer share one commit. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class ReportPublication {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ReportPublication.class);
    @org.springframework.beans.factory.annotation.Value("${vapt.mail.enabled:false}")
    private boolean sendNotices;
    private final JdbcTemplate jdbc;
    private static final List<String> HISTORY = List.of("_batch_presence","_reconciliation","_finding_change");
    public ReportPublication(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private String section(ImportBatch b) {
        return ReportType.valueOf(b.getReportSection().getId()).name();
    }

    public void prepare(ImportBatch b) {
        String s = section(b);
        clear(s);
        jdbc.update("insert into candidate_"+s+"_finding select * from "+s+"_finding where lifecycle_state<>'WITHDRAWN'");
        jdbc.update("update report_publication set candidate_id=?, predecessor_id=(select id from import_"+s+
                "_batch where is_active) where section_id=?", b.getId(), s);
    }

    private void clear(String s) {
        List<String> tables = new java.util.ArrayList<>(HISTORY.stream()
                .map(suffix -> "candidate_" + s + suffix).toList());
        tables.add("candidate_" + s + "_finding");
        clearPrivateTables(tables);
    }

    private void clearPrivateTables(List<String> tables) {
        String permissionChecks = tables.stream()
                .map(table -> "has_table_privilege('" + table + "', 'TRUNCATE')")
                .collect(Collectors.joining(" and "));
        if (Boolean.TRUE.equals(jdbc.queryForObject("select " + permissionChecks, Boolean.class))) {
            // The section's candidate tables are private to the serialized publisher.
            // TRUNCATE is transactional and avoids writing WAL for every deleted row.
            jdbc.execute("truncate table " + String.join(", ", tables));
        } else {
            for (String table : tables) jdbc.update("delete from " + table);
        }
    }

    public void discard(ImportBatch b) {
        String s = section(b);
        if (jdbc.update("update report_publication set candidate_id=null where section_id=? and candidate_id=?",s,b.getId())==1)
            clear(s);
    }

    private void restoreFrom(String s, String prefix) {
        String live = s+"_finding";
        String assignments = assignments(live, "excluded");
        jdbc.update("insert into "+live+" as dest select * from "+prefix+live+
                " where true on conflict(id) do update set "+assignments+" where dest is distinct from excluded");
    }

    private void refreshPageStatistics(String live) {
        jdbc.execute("analyze " + live + " (lifecycle_state,updated_at,id,ip_address,application_name)");
    }

    private String assignments(String live, String sourceAlias) {
        return jdbc.queryForList("select quote_ident(attname) from pg_attribute where attrelid=cast(? as regclass) "
                + "and attnum>0 and not attisdropped and attname<>'id' order by attnum", String.class, live)
                .stream().map(column -> {
                    String value = sourceAlias + "." + column;
                    // Reuse unchanged large live values instead of copying candidate TOAST data.
                    if (column.equals("source_values") || column.equals("results") || column.equals("detailed_finding_description"))
                        value = "case when dest." + column + "=" + value + " then dest." + column + " else " + value + " end";
                    return column + "=" + value;
                }).collect(Collectors.joining(","));
    }

    public void publish(ImportBatch b) {
        String s = section(b);
        long started = System.nanoTime();
        if (jdbc.update("update report_publication set published_id=candidate_id,rollback_id=predecessor_id,candidate_id=null "+
                "where section_id=? and candidate_id=? and predecessor_id is not distinct from "+
                "(select id from import_"+s+"_batch where is_active)",s,b.getId())!=1)
            throw new ConflictException("STALE_REPORT","Report changed during processing.");
        String live = s + "_finding";
        String candidate = "candidate_" + live;
        String backup = "previous_" + live;
        ReportType t = ReportType.valueOf(s);
        // Private candidate tables are truncated between runs. Plan with this upload's cardinality.
        jdbc.execute("analyze " + candidate + " (id, first_seen_batch_id, last_seen_batch_id, closed_batch_id, "
                + t.getIdentityColumn() + ")");
        // Reduce spill during large joins without changing the pool or WAL.
        String priorMemory = jdbc.queryForObject("show work_mem", String.class);
        jdbc.queryForObject("select set_config('work_mem', greatest(pg_size_bytes(current_setting('work_mem'))/1024,32768)::text || 'kB',true)", String.class);
        clearPrivateTables(List.of(backup));
        int previous = jdbc.update("insert into " + backup + " select * from " + live + " where lifecycle_state<>'WITHDRAWN'");
        long backupWritten = System.nanoTime();
        if (previous == 0) {
            jdbc.update("insert into " + live + " select * from " + candidate);
        } else {
            // The worker stamps findings it observed and findings it closed with this batch ID.
            jdbc.update("update " + live + " dest set " + assignments(live,"source")
                    + " from " + candidate + " source where dest.id=source.id and "
                    + "source.first_seen_batch_id is distinct from ? and (source.last_seen_batch_id=? or source.closed_batch_id=?)", b.getId(), b.getId(), b.getId());
            jdbc.update("insert into " + live + " select * from " + candidate + " where first_seen_batch_id=?", b.getId());
        }
        // Refresh the live page-index estimates before the first request after publication.
        refreshPageStatistics(live);
        jdbc.update("insert into " + s + "_finding_totals select * from " + s + "_grouped");
        if(sendNotices) jdbc.update("insert into report_notice (batch_id,section_id,recipient_id,kind) values (?,?,0,'PUBLISHED') on conflict do nothing",b.getId(),s);
        long findingsWritten = System.nanoTime();
        for (String suffix : HISTORY) {
            long start = System.nanoTime();
            int rows = jdbc.update("insert into "+s+suffix+" select * from candidate_"+s+suffix+" where batch_id=?", b.getId());
            log.info("operation=report.publication.history batchId={} table={} rows={} durationMs={}",
                    b.getId(),s+suffix,rows,millis(System.nanoTime()-start));
        }
        long historyWritten = System.nanoTime();
        jdbc.update("insert into " + s + "_enrichment_links (batch_id,source_row_number,finding_id)"
                + " select r.batch_id,r.source_row_number,f.id from " + s + "_stage r join "
                + candidate + " f on f." + t.getIdentityColumn() + "=r." + t.getStageIdentityColumn()
                + " where r.batch_id=? and f.last_seen_batch_id=r.batch_id order by r.source_row_number", b.getId());
        jdbc.queryForObject("select set_config('work_mem',?,true)",String.class,priorMemory);
        long lineageLinked = System.nanoTime();
        clear(s);
        log.info("operation=report.publication event=rows_written batchId={} reportType={} predecessorRows={} backupMs={} findingsMs={} historyMs={} lineageMs={} candidateCleanupMs={}",
                b.getId(), s, previous, millis(backupWritten - started), millis(findingsWritten - backupWritten), millis(historyWritten - findingsWritten),
                millis(lineageLinked - historyWritten), millis(System.nanoTime() - lineageLinked));
    }

    private static long millis(long nanos) { return nanos / 1_000_000L; }

    public void refreshDashboardModels(ImportBatch batch) {
        jdbc.queryForList("select refresh_dashboard_models(?)",section(batch));
    }

    public UUID rollback(ImportBatch b) {
        String s = section(b);
        var ids = jdbc.query("update report_publication set published_id=null where section_id=? and published_id=? "+
                "and candidate_id is null returning rollback_id",(rs,n)->rs.getObject(1,UUID.class),s,b.getId());
        if (ids.isEmpty()) throw new ConflictException("NO_ROLLBACK","Only the latest publication with a saved recovery point can be restored.");
        // Keep IDs and dependent notes/actions intact, release identities for a corrected upload.
        jdbc.update("update "+s+"_finding set lifecycle_state='WITHDRAWN',uid=null,record_id=null where first_seen_batch_id=?",b.getId());
        restoreFrom(s,"previous_");
        refreshPageStatistics(s+"_finding");
        jdbc.update("update report_notice set status='SUPPRESSED' where batch_id=? and status='PENDING'",b.getId());
        if(sendNotices) jdbc.update("insert into report_notice(batch_id,section_id,recipient_id,kind) "
                + "select batch_id,section_id,recipient_id,'CORRECTION' from report_notice where batch_id=? "
                + "and recipient_id>0 and status in ('SENT','SENDING') and kind='PUBLISHED' on conflict do nothing",b.getId());
        jdbc.update("update import_"+s+"_batch set hash_lock=null,version_number=version_number+1 "+
                "where status='MERGED' and diagnostics::jsonb ->> 'mergedIntoBatchId' = ?",b.getId().toString());
        return ids.getFirst();
    }
}
