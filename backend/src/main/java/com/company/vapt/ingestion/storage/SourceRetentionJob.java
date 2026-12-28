package com.company.vapt.ingestion.storage;

import com.company.vapt.cmdb.domain.CmdbDatasetType;
import com.company.vapt.report.domain.ReportType;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Removes successful upload bytes only. History and rollback use the persisted database records. */
@Component
public class SourceRetentionJob {
    private static final Logger log = LoggerFactory.getLogger(SourceRetentionJob.class);
    private static final Pattern UPLOAD = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.dat");
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Path root;
    private final int days;

    public SourceRetentionJob(JdbcTemplate jdbc, PlatformTransactionManager manager, StorageProperties storage,
            @Value("${vapt.storage.source-retention-days:${VAPT_SOURCE_RETENTION_DAYS:30}}") int days) {
        if (days < 0) throw new IllegalArgumentException("Source retention days must be non-negative");
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.root = storage.getRootPath();
        this.days = days;
    }

    @Scheduled(cron="${vapt.storage.source-retention-cron:0 15 3 * * *}", zone="Asia/Kolkata")
    public void clean() {
        if (days == 0) return;
        Timestamp cutoff = Timestamp.from(Instant.now().minus(days, ChronoUnit.DAYS));
        for (ReportType type : ReportType.values()) cleanTable(type, cutoff);
        cleanTable(null, cutoff);
    }

    private record Source(UUID id, String dataset, String path) {}

    private void cleanTable(ReportType type, Timestamp cutoff) {
        boolean cmdb = type == null;
        String table = cmdb ? "cmdb_import_batch" : "import_" + type.name() + "_batch";
        String eligible = cmdb ? "status='READY'" : "status in ('COMMITTED','MERGED','ROLLED_BACK')";
        String select = "select id," + (cmdb ? "dataset_key" : "null") + ",stored_path from " + table
                + " where " + eligible + " and source_purged_at is null and completed_at<=?"
                + " and (cast(? as uuid) is null or id>?) order by id limit 50 for update skip locked";
        UUID cursor = null;
        do {
            UUID last = cursor;
            cursor = transaction.execute(tx -> {
                var page = jdbc.query(select, (rs,n) -> new Source(rs.getObject(1, UUID.class),rs.getString(2),rs.getString(3)),
                        cutoff,last,last);
                for (Source source : page) {
                    try {
                        String dataset = cmdb ? CmdbDatasetType.valueOf(source.dataset()).name() : type.name();
                        purge(root, cmdb, dataset, source.path());
                    } catch (IOException | IllegalArgumentException | SecurityException failure) {
                        log.warn("Source retention skipped table={} id={} reason={}", table,source.id(),failure.getClass().getSimpleName());
                        continue;
                    }
                    jdbc.update("update " + table + " set source_purged_at=current_timestamp where id=?", source.id());
                }
                return page.isEmpty() ? null : page.getLast().id();
            });
        } while (cursor != null);
    }

    static void purge(Path root, boolean cmdb, String dataset, String path) throws IOException {
        // Only immutable generated paths qualify. Do not follow links or junctions into another directory.
        String prefix = dataset + "/";
        if (path == null || !path.startsWith(prefix) || !UPLOAD.matcher(path.substring(prefix.length())).matches())
            throw new IllegalArgumentException("Unexpected source path");
        Path storage = root.toRealPath();
        Path file = (cmdb ? storage.resolve("cmdb") : storage).resolve(path);
        if (!file.normalize().startsWith(storage)) throw new IllegalArgumentException("Invalid source path");
        try {
            if (!file.getParent().toRealPath().equals(file.getParent())
                    || !Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile())
                throw new IOException("Invalid source file");
            Files.deleteIfExists(file);
        } catch (NoSuchFileException alreadyRemoved) {
            // Crash recovery: a previous delete may have succeeded before the marker committed.
        }
    }
}
