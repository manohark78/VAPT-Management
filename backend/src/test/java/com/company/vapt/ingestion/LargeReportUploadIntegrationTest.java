package com.company.vapt.ingestion;

import com.company.vapt.cmdb.service.CmdbManagementService;
import com.company.vapt.finding.service.ExportJobService;
import com.company.vapt.finding.service.ReportExportService;
import com.company.vapt.ingestion.service.ImportJobWorker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;


@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "vapt.dashboard.cache.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=20",
        "spring.datasource.hikari.minimum-idle=5",
        "vapt.storage.root-dir=./target/large-report-uploads",
        "vapt.export.storage-dir=./target/large-report-exports",
        "logging.level.com.company.vapt=INFO",
        "logging.level.org.flywaydb=INFO",
        "vapt.reconciliation.batch-size=1000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "vapt.validate.upload", matches = "true")
class LargeReportUploadIntegrationTest {
    private static final String ADMIN = "manohar.kaloni@transunion.com";
    private static final String ENDPOINT = "/api/reports/internal-va/imports";
    private static final int ROWS = Integer.getInteger("vapt.upload.test.rows", 150_123);
    private static final int CHANGED = Math.max(ROWS / 100, 1);
    private static final LocalDate FIRST = LocalDate.now().minusDays(3);

    @Autowired MockMvc mvc;
    @Autowired com.company.vapt.finding.service.PowerPointExportService decks;
    @Autowired JdbcTemplate jdbc;
    @Autowired ImportJobWorker worker;
    @Autowired CmdbManagementService cmdbManagementService;
    @Autowired ExportJobService exports;
    @Autowired com.zaxxer.hikari.HikariDataSource dataSource;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @LocalServerPort int serverPort;

    @Test
    void uploadsEnrichesPublishesReconcilesAndExports(@TempDir Path temporaryDirectory) throws Exception {
        seedCmdb();
        System.out.println("UPLOAD_BENCH postgres " + jdbc.queryForMap("""
                select current_setting('max_wal_size') as max_wal_size,
                       current_setting('checkpoint_timeout') as checkpoint_timeout,
                       current_setting('checkpoint_completion_target') as checkpoint_completion_target,
                       current_setting('fsync') as fsync,
                       current_setting('synchronous_commit') as synchronous_commit,
                       current_setting('full_page_writes') as full_page_writes
                """));
        if (Boolean.getBoolean("vapt.validate.http-load")) {
            try (var load = new UploadApiLoad(serverPort)) {
                load.loginUsers(jdbc, passwordEncoder);
                runSnapshots(Boolean.getBoolean("vapt.validate.http-overlap") ? load : null);
                if(Boolean.getBoolean("vapt.validate.mixed")) {
                    try(var window=load.start("simultaneous-exports",50)) {
                        verifyConcurrentExports();
                    }
                    awaitLoadDrain(50);
                } else verifyExport(temporaryDirectory);
                for (int users : new int[]{25, 50, 100}) {
                    load.sweep(users, java.time.Duration.ofSeconds(30));
                    awaitLoadDrain(users);
                }
            }
        } else {
            runSnapshots(null);
            verifyExport(temporaryDirectory);
        }
    }

    /** A timed-out HTTP client can leave a server request running until its SQL exits. */
    private void awaitLoadDrain(int users) throws InterruptedException {
        var pool = dataSource.getHikariPoolMXBean();
        long start = System.nanoTime();
        long limit = java.time.Duration.ofSeconds(90).toNanos();
        while ((pool.getActiveConnections() != 0 || pool.getThreadsAwaitingConnection() != 0)
                && System.nanoTime() - start < limit) {
            Thread.sleep(250);
        }
        System.out.printf("API_DRAIN users=%d drainMs=%d active=%d waiting=%d%n",
                users, elapsed(start), pool.getActiveConnections(), pool.getThreadsAwaitingConnection());
        assertEquals(0, pool.getActiveConnections(), "Prior HTTP wave still holds database connections");
        assertEquals(0, pool.getThreadsAwaitingConnection(), "Prior HTTP wave is still waiting for connections");
    }

    private void runSnapshots(UploadApiLoad load) throws Exception {
        try (var ignored = load == null ? null : load.start("baseline-import", 50)) {
            upload(FIRST, 0, "baseline");
        }
        assertEquals(ROWS, count("select count(*) from internal_va_finding where lifecycle_state='OPEN'"));
        assertEquals(ROWS, count("select count(*) from internal_va_finding where application_name='TransUnion Portal'"));
        assertEquals(0, count("select count(*) from internal_va_stage"));

        if (!Boolean.getBoolean("vapt.upload.baseline.only")) {
            try (var ignored = load == null ? null : load.start("follow-up-import", 50)) {
                upload(FIRST.plusDays(1), CHANGED, "follow-up");
            }
            assertEquals(ROWS, count("select count(*) from internal_va_finding where lifecycle_state='OPEN'"));
            assertEquals(CHANGED, count("select count(*) from internal_va_finding where lifecycle_state='CLOSED'"));
            assertEquals(0, count("select count(*) from internal_va_stage"));
        }
    }

    private void verifyConcurrentExports() throws Exception {
        var admin=new TestingAuthenticationToken(ADMIN,"","ROLE_ADMIN");
        var user=new TestingAuthenticationToken("load-1@example.test","","ROLE_USER");
        var filters=new ReportExportService.Filters(null,null,null,null,null,null,null,null,null,null);
        var start=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a=pool.submit(()->{start.await();return exports.create("internal-va",admin,filters);});
            var u=pool.submit(()->{start.await();return exports.create("internal-va",user,filters);});
            start.countDown();
            var first=a.get(30,java.util.concurrent.TimeUnit.SECONDS);
            var second=u.get(30,java.util.concurrent.TimeUnit.SECONDS);
            assertNotEquals(first.id(),second.id());
            assertTrue(exports.find(first.id(),user).isEmpty());
            assertTrue(exports.find(second.id(),admin).isEmpty());
            // The production queue serializes Excel writes. PPT is independent of the Excel worker.
            var ppt=pool.submit(()->{
                long began=System.nanoTime();
                var bytes=new java.io.ByteArrayOutputStream();
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(admin);
                try { decks.writeExecutiveDeck(admin,null,null,bytes); }
                finally { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }
                System.out.printf("CONCURRENT_EXPORT pptMs=%d bytes=%d%n",elapsed(began),bytes.size());
                try(var deck=new org.apache.poi.xslf.usermodel.XMLSlideShow(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
                    return deck.getSlides().size();
                }
            });
            for(int i=0;i<2;i++){
                long began=System.nanoTime();
                exports.runNext();
                System.out.printf("CONCURRENT_EXPORT workbook=%d ms=%d%n",i+1,elapsed(began));
            }
            assertTrue(ppt.get(90,java.util.concurrent.TimeUnit.SECONDS)>0);
            for(var result:List.of(exports.find(first.id(),admin).orElseThrow(),exports.find(second.id(),user).orElseThrow())) {
                assertEquals("COMPLETED",result.status(),result.errorMessage());
                assertEquals(ROWS,result.rowsWritten());
            }
        }
    }

    private void verifyExport(Path temporaryDirectory) throws Exception {
        var admin = new TestingAuthenticationToken(ADMIN, "", "ROLE_ADMIN");
        var filters = new ReportExportService.Filters(null, null, null, null, null, null, null, null, null, null);
        long start = System.nanoTime();
        var queued = exports.create("internal-va", admin, filters);
        exports.runNext();
        var result = exports.find(queued.id(), admin).orElseThrow();
        long generated = elapsed(start);
        assertEquals("COMPLETED", result.status(), result.errorMessage());
        assertEquals(ROWS, result.rowsWritten());
        Path workbook = temporaryDirectory.resolve("downloaded.xlsx");
        try (var download = exports.download(queued.id(), admin)) {
            Files.copy(download, workbook);
        }
        long worksheetBytes;
        // The ZIP central directory provides definitive sizes for POI's streamed ZIP64 entries.
        try (var zip = new ZipFile(workbook.toFile())) {
            var worksheet = zip.getEntry("xl/worksheets/sheet1.xml");
            assertNotNull(worksheet);
            try (var xml = zip.getInputStream(worksheet)) {
                worksheetBytes = xml.transferTo(OutputStream.nullOutputStream());
            }
        }
        assertTrue(worksheetBytes > ROWS);
        System.out.printf("UPLOAD_BENCH export rows=%d generatedMs=%d workbookBytes=%d worksheetBytes=%d%n",
                result.rowsWritten(), generated, Files.size(workbook), worksheetBytes);
    }

    private void upload(LocalDate date, int offset, String phase) throws Exception {
        var csv = new StringBuilder("UID,Targets,Display Name,Risk Rating,Hostname,Severity,Results\n");
        String evidence = "Synthetic finding evidence from a local test fixture. ".repeat(6);
        for (int row = 1; row <= ROWS; row++) {
            int id = row + offset;
            csv.append("SCALE-").append(id).append(",10.20.30.40,Finding ").append(id)
                    .append(",High,web01,HIGH,").append(evidence).append(id).append('\n');
        }
        byte[] data = csv.toString().getBytes(UTF_8);
        var file = new MockMultipartFile("file", phase + ".csv", "text/csv", data);
        long start = System.nanoTime();
        var walBefore = walSnapshot();
        var response = mvc.perform(multipart(ENDPOINT).file(file)
                .param("reportDate", date.toString()).param("completeSnapshot", "true")
                .with(user(ADMIN).roles("ADMIN")).with(csrf())).andReturn().getResponse();
        long acceptedMs = elapsed(start);
        assertEquals(202, response.getStatus(), response.getContentAsString());
        UUID id = UUID.fromString(com.jayway.jsonpath.JsonPath.read(response.getContentAsString(), "$.data.id"));
        worker.dispatchNext();
        if ("REVIEW_REQUIRED".equals(status(id))) {
            assertTrue(offset > 0, "The first snapshot should not require closure approval");
            assertEquals(ROWS, count("select count(*) from internal_va_finding where lifecycle_state='OPEN'"));
            var approval = mvc.perform(post(ENDPOINT + "/" + id + "/snapshot-review/approve")
                    .contentType("application/json").content("{\"reason\":\"Reviewed synthetic snapshot change\"}")
                    .with(user(ADMIN).roles("ADMIN")).with(csrf())).andReturn().getResponse();
            assertEquals(202, approval.getStatus(), approval.getContentAsString());
            worker.dispatchNext();
        }
        assertEquals("COMMITTED", status(id), "Batch " + id);
        long publishedMs = elapsed(start);
        assertEquals(ROWS, jdbc.queryForObject("select accepted_rows from import_internal_va_batch where id=?", Integer.class, id));
        // Count the narrow association table. Validate the compatibility view separately
        // so a full view-to-findings join cannot dominate the upload benchmark.
        assertEquals(ROWS, jdbc.queryForObject("""
                select count(*) from internal_va_enrichment_links
                where batch_id=? and finding_id is not null
                """, Integer.class, id));
        assertEquals(ROWS, jdbc.queryForObject("""
                select count(*) from internal_va_enrichment_lineage_rows where batch_id=?
                """, Integer.class, id));
        UUID firstLink = jdbc.queryForObject("""
                select finding_id from internal_va_enrichment_lineage
                where batch_id=? and source_row_number=2
                """, UUID.class, id);
        assertNotNull(firstLink);
        assertEquals("SCALE-" + (offset + 1), jdbc.queryForObject(
                "select uid from internal_va_finding where id=?", String.class, firstLink));
        assertEquals(ROWS, jdbc.queryForObject("""
                select count(*) from internal_va_batch_presence
                where batch_id=? and classification <> 'MISSING_FROM_COMPLETE_SNAPSHOT'
                """, Integer.class, id));
        System.out.printf("UPLOAD_BENCH phase=%s rows=%d fileBytes=%d ackMs=%d publishedMs=%d totalMs=%d batchId=%s%n",
                phase, ROWS, data.length, acceptedMs, publishedMs, elapsed(start), id);
        var walAfter = walSnapshot();
        long bytes = jdbc.queryForObject("select pg_wal_lsn_diff(cast(? as pg_lsn),cast(? as pg_lsn))",
                Long.class, walAfter.lsn(), walBefore.lsn());
        System.out.printf("UPLOAD_BENCH wal phase=%s bytes=%d requestedCheckpoints=%d timedCheckpoints=%d%n",
                phase, bytes, walAfter.requested() - walBefore.requested(), walAfter.timed() - walBefore.timed());
    }

    private WalSnapshot walSnapshot() {
        return jdbc.queryForObject("""
                select pg_current_wal_insert_lsn()::text, num_requested, num_timed from pg_stat_checkpointer
                """, (rs, n) -> new WalSnapshot(rs.getString(1), rs.getLong(2), rs.getLong(3)));
    }

    private record WalSnapshot(String lsn, long requested, long timed) {}

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private String status(UUID id) {
        return jdbc.queryForObject("select status from import_internal_va_batch where id=?", String.class, id);
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }

    private void seedCmdb() {
        ensureDataset("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org4,Org5,Org6\n");
        ensureDataset("SERVER", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\nweb01,10.20.30.40,web01.example.test,TransUnion Portal,Production,Alice,APP-1,Web 01,Yes\n");
        ensureDataset("NETWORK", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\nnet01,10.20.30.41,net01.example.test,TransUnion Network,Production,Alice,APP-1,Net 01,Yes\n");
        ensureDataset("GCP", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\ngcp01,10.20.30.42,gcp01.example.test,TransUnion GCP,Production,Alice,APP-1,GCP 01,Yes\n");
        ensureDataset("APPLICATION_INVENTORY", "ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-1,Owner One,Owner Two\n");
    }

    private void ensureDataset(String key, String csv) {
        if (cmdbManagementService.active(key) != null) return;
        MockMultipartFile file = new MockMultipartFile("file", key.toLowerCase() + ".csv", "text/csv", csv.getBytes());
        var draft = cmdbManagementService.beginUpload(key, file, ADMIN);
        @SuppressWarnings("unchecked") List<java.util.Map<String, Object>> candidates = (List<java.util.Map<String, Object>>) draft.get("candidates");
        java.util.Map<String, Object> candidate = candidates.getFirst();
        @SuppressWarnings("unchecked") java.util.Map<String, Integer> mapping = (java.util.Map<String, Integer>) candidate.get("suggestedMapping");
        var completed = cmdbManagementService.confirm(UUID.fromString(draft.get("id").toString()),
                ((Number) candidate.get("sheetIndex")).intValue(), ((Number) candidate.get("headerRow")).intValue(),
                mapping, ADMIN);
        assertEquals("READY", completed.get("status"));
    }

}
