package com.company.vapt.finding.service;

import com.company.vapt.common.exception.ConflictException;
import com.company.vapt.common.exception.ResourceNotFoundException;
import com.company.vapt.common.exception.VaptException;
import com.company.vapt.common.coordination.DatabaseAdvisoryLock;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import org.springframework.http.HttpStatus;
import com.company.vapt.report.domain.ReportSectionRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Durable asynchronous XLSX jobs with owner checks and restart-safe queue claiming. */
@Service
public class ExportJobService {
    private static final Logger log = LoggerFactory.getLogger(ExportJobService.class);
    private static final Duration STALE_AFTER = Duration.ofMinutes(5);
    private static final Duration RETENTION = Duration.ofHours(24);

    private final JdbcTemplate jdbc;
    private final ReportExportService exports;
    private final ReportSectionRegistry sections;
    private final ImportBatchRepository batches;
    private final DatabaseAdvisoryLock workerLock;
    private final Path root;
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicReference<UUID> activeJobId = new AtomicReference<>();
    private final ScheduledExecutorService heartbeatExecutor;

    public ExportJobService(JdbcTemplate jdbc, ReportExportService exports, ReportSectionRegistry sections,
            ImportBatchRepository batches, DatabaseAdvisoryLock workerLock,
            @Value("${vapt.export.storage-dir:./data/storage/exports}") String root,
            @Value("${vapt.export.heartbeat-interval-ms:30000}") long heartbeatIntervalMs) {
        this.jdbc = jdbc;
        this.exports = exports;
        this.sections = sections;
        this.batches = batches;
        this.workerLock = workerLock;
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "vapt-export-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        this.heartbeatExecutor.scheduleWithFixedDelay(this::heartbeatActiveJob,
                heartbeatIntervalMs, heartbeatIntervalMs, TimeUnit.MILLISECONDS);
    }

    @Transactional
    public Job create(String sectionId, Authentication auth, ReportExportService.Filters filters) {
        String section = sections.resolve(sectionId).name();
        assertNoImportInProgress(section);
        String owner = auth.getName();
        // Serialize requests from the same user, including concurrent browser retries.
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, owner);
        Integer active = jdbc.queryForObject(
                "select count(*) from report_export_job where requested_by=? and status in ('QUEUED','RUNNING')",
                Integer.class, owner);
        if (active != null && active > 0)
            throw new VaptException("EXPORT_ALREADY_RUNNING", "You already have an export queued or running.", HttpStatus.TOO_MANY_REQUESTS);

        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        String role = auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")) ? "ADMIN" : "USER";
        jdbc.update("insert into report_export_job(id,report_type,requested_by,actor_role,status,ip_address,application_name,app_tag,risk_rating,compliance,environment,query_text,severity,sort_field,sort_direction,created_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, section, owner, role, "QUEUED", filters.ipAddress(), filters.application(), filters.appTag(),
                filters.riskRating(), filters.compliance(), filters.environment(), filters.query(), filters.severity(),
                filters.sort(), filters.direction(), Timestamp.from(now));
        return find(id, auth).orElseThrow();
    }

    public void assertNoImportInProgress(String sectionId) {
        String section = sections.resolve(sectionId).name();
        if (batches.findInProgressBatch(section).isPresent())
            throw new VaptException("EXPORT_BLOCKED_IMPORT_RUNNING",
                    "Export is paused while this report import is processing. Try again after it completes.", HttpStatus.TOO_MANY_REQUESTS);
    }

    public Optional<Job> find(UUID id, Authentication auth) {
        List<Job> jobs = jdbc.query("select * from report_export_job where id=?", this::job,id);
        return jobs.stream().filter(j->j.requestedBy().equalsIgnoreCase(auth.getName())).findFirst();
    }

    private Job job(java.sql.ResultSet rs,int n) throws java.sql.SQLException {
        return
                new Job(rs.getObject("id", UUID.class), rs.getString("report_type"), rs.getString("status"),
                        rs.getString("requested_by"), rs.getTimestamp("created_at").toInstant(),
                        instant(rs, "started_at"), instant(rs, "completed_at"), rs.getString("error_message"),rs.getLong("rows_written"),instant(rs,"expires_at"));
    }

    public String canonical(String section) { return sections.resolve(section).name(); }

    public List<Job> history(String section,Authentication auth) {
        return jdbc.query("select * from report_export_job where requested_by=? and report_type=? order by created_at desc limit 25",
                this::job,auth.getName(),canonical(section));
    }

    public void cancel(String section,UUID id,Authentication auth) {
        if(jdbc.update("update report_export_job set status='CANCELLED',completed_at=current_timestamp "+
                "where id=? and report_type=? and requested_by=? and status in ('RUNNING','QUEUED')",
                id,canonical(section),auth.getName())!=1) throw new ConflictException("JOB_CHANGED","Refresh the download list.");
    }

    public InputStream download(UUID id, Authentication auth) throws java.io.IOException {
        Job job = find(id, auth).orElseThrow(() -> new ResourceNotFoundException("ExportJob", id.toString()));
        if (!"COMPLETED".equals(job.status()) || (job.expiresAt()!=null && !job.expiresAt().isAfter(Instant.now()))) throw new ConflictException("EXPORT_NOT_READY", "Export is not ready for download.");
        String value = jdbc.queryForObject("select file_path from report_export_job where id=?", String.class, id);
        if (value == null) throw new ResourceNotFoundException("ExportFile", id.toString());
        Path file = Path.of(value).toAbsolutePath().normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) throw new ResourceNotFoundException("ExportFile", id.toString());
        return Files.newInputStream(file);
    }

    @Scheduled(fixedDelayString = "${vapt.export.worker-poll-ms:2000}")
    public void runNext() {
        failStaleJobs();
        expireJobs();
        if (!running.compareAndSet(false, true)) return;
        UUID id = null;
        Path partial = null;
        Path target = null;
        try (DatabaseAdvisoryLock.Lease lease = workerLock.tryAcquire("vapt:export-worker")) {
            if (lease == null) return;
            Instant now = Instant.now();
            List<UUID> claimed = jdbc.query("""
                    update report_export_job
                    set status='RUNNING', started_at=coalesce(started_at, ?), heartbeat_at=?
                    where id=(select id from report_export_job where status='QUEUED'
                              and report_type not in (%s)
                              order by created_at for update skip locked limit 1)
                    returning id
                    """.formatted(ImportBatchRepository.busyReportTypesSql()), (rs, n) -> rs.getObject(1, UUID.class), Timestamp.from(now), Timestamp.from(now));
            if (claimed.isEmpty()) return;
            id = claimed.getFirst();
            activeJobId.set(id);

            Map<String, Object> data = jdbc.queryForMap("select * from report_export_job where id=?", id);
            // A job may have been queued before an import started. Do not fail it or
            // export across an active reconciliation; leave it queued for the next poll.
            if (batches.findInProgressBatch(String.valueOf(data.get("report_type"))).isPresent()) {
                jdbc.update("update report_export_job set status='QUEUED',started_at=null,heartbeat_at=null where id=? and status='RUNNING'", id);
                return;
            }
            String role = String.valueOf(data.get("actor_role"));
            Authentication auth = UsernamePasswordAuthenticationToken.authenticated(
                    String.valueOf(data.get("requested_by")), null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + role)));
            ReportExportService.Filters filters = new ReportExportService.Filters(str(data, "ip_address"),
                    str(data, "application_name"), str(data, "app_tag"), str(data, "risk_rating"),
                    str(data, "compliance"), str(data, "environment"), str(data, "query_text"),
                    str(data, "severity"), str(data, "sort_field"), str(data, "sort_direction"));

            Files.createDirectories(root);
            target = root.resolve(id + ".xlsx");
            partial = root.resolve(id + ".xlsx.part");
            Files.deleteIfExists(partial);
            try (var output = Files.newOutputStream(partial)) {
                exports.writeExcel(String.valueOf(data.get("report_type")), auth, filters, output,rows -> {
                    // Use an independent connection so progress is visible while the cursor is open.
                    try (var c=java.util.Objects.requireNonNull(jdbc.getDataSource()).getConnection();
                            var update=c.prepareStatement("update report_export_job set rows_written=? where id=? and status='RUNNING'")) {
                        update.setLong(1,rows); update.setObject(2,claimed.getFirst());
                        if(update.executeUpdate()!=1) throw new java.util.concurrent.CancellationException();
                    } catch(java.sql.SQLException e) { throw new IllegalStateException("Export progress unavailable",e); }
                });
            }
            try {
                Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
            }
            Instant completed = Instant.now();
            int completedRows = jdbc.update("update report_export_job set status='COMPLETED',completed_at=?,heartbeat_at=?,expires_at=?,file_path=?,error_message=null where id=? and status='RUNNING'",
                    Timestamp.from(completed), Timestamp.from(completed), Timestamp.from(completed.plus(RETENTION)), target.toString(), id);
            if (completedRows != 1) throw new IllegalStateException("Export job lost its running status before publication");
        } catch (java.util.concurrent.CancellationException cancelled) {
            deleteQuietly(partial);
        } catch (Exception failure) {
            log.error("Export job failed: jobId={} errorType={}", id, failure.getClass().getSimpleName(), failure);
            deleteQuietly(partial);
            deleteQuietly(target);
            if (id != null) {
                jdbc.update("update report_export_job set status='FAILED',completed_at=?,heartbeat_at=?,error_message=? where id=? and status='RUNNING'",
                        Timestamp.from(Instant.now()), Timestamp.from(Instant.now()),
                        "Export could not be completed. Retry with narrower filters or try again later.", id);
            }
        } finally {
            if (id != null) activeJobId.compareAndSet(id, null);
            running.set(false);
        }
    }

    private void heartbeatActiveJob() {
        UUID id = activeJobId.get();
        if (id == null) return;
        try {
            jdbc.update("update report_export_job set heartbeat_at=? where id=? and status='RUNNING'",
                    Timestamp.from(Instant.now()), id);
        } catch (RuntimeException failure) {
            log.warn("Export heartbeat update failed: jobId={} errorType={}", id, failure.getClass().getSimpleName());
        }
    }

    private void failStaleJobs() {
        Instant cutoff = Instant.now().minus(STALE_AFTER);
        List<UUID> stale = jdbc.query("select id from report_export_job where status='RUNNING' and coalesce(heartbeat_at,started_at,created_at)<?",
                (rs, n) -> rs.getObject(1, UUID.class), Timestamp.from(cutoff));
        jdbc.update("update report_export_job set status='FAILED',completed_at=?,error_message=? where status='RUNNING' and coalesce(heartbeat_at,started_at,created_at)<?",
                Timestamp.from(Instant.now()), "Export worker stopped before completing this job. Submit a new export job.", Timestamp.from(cutoff));
        stale.forEach(id -> deleteQuietly(root.resolve(id + ".xlsx.part")));
    }

    private void expireJobs() {
        // Publish EXPIRED and detach the file path atomically before filesystem cleanup,
        // so new downloads cannot start against a file being removed.
        List<String> expired = jdbc.query("update report_export_job set status='EXPIRED',file_path=null where status='COMPLETED' and coalesce(expires_at,completed_at + interval '24 hours')<=? and file_path is not null returning file_path",
                (rs, n) -> rs.getString(1), Timestamp.from(Instant.now()));
        for (String path : expired) deleteQuietly(Path.of(path));
    }

    private void deleteQuietly(Path path) {
        if (path == null) return;
        try {
            Path normalized = path.toAbsolutePath().normalize();
            if (normalized.startsWith(root)) Files.deleteIfExists(normalized);
        } catch (Exception failure) {
            log.warn("Export file cleanup failed: errorType={}", failure.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public void stopHeartbeat() {
        heartbeatExecutor.shutdownNow();
    }

    private static String str(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value == null ? null : value.toString();
    }

    private static Instant instant(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    public record Job(UUID id, String reportType, String status, String requestedBy, Instant createdAt,
            Instant startedAt, Instant completedAt, String errorMessage, long rowsWritten, Instant expiresAt) { }
}
