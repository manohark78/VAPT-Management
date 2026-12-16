//package com.company.vapt.enrichment;
//
//import com.company.vapt.finding.entity.Finding;
//
//import ch.qos.logback.classic.Logger;
//import ch.qos.logback.classic.spi.ILoggingEvent;
//import ch.qos.logback.core.read.ListAppender;
//import org.apache.poi.ss.usermodel.CellType;
//import org.apache.poi.xssf.usermodel.XSSFWorkbook;
//import com.company.vapt.cmdb.service.CmdbManagementService;
//import com.company.vapt.cmdb.domain.CmdbDatasetType;
//import com.company.vapt.report.domain.ReportType;
//import com.company.vapt.cmdb.repository.CmdbRecordLookupRepository;
//import com.company.vapt.cmdb.entity.CmdbVersion;
//import com.company.vapt.cmdb.repository.CmdbVersionRepository;
//import com.company.vapt.enrichment.service.EnrichmentRunCoordinator;
//import com.company.vapt.enrichment.service.CmdbLookupIndexService;
//import com.company.vapt.enrichment.entity.EnrichmentRun;
//import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
//import com.company.vapt.enrichment.entity.ReportRecordEnrichment;
//import com.company.vapt.enrichment.repository.ReportRecordEnrichmentRepository;
//import com.company.vapt.finding.repository.FindingRepository;
//import com.company.vapt.finding.repository.FindingCommentRepository;
//import com.company.vapt.finding.repository.FindingReadRepository;
//import com.company.vapt.finding.repository.FindingEventRepository;
//import com.company.vapt.finding.service.FindingReconciliationWorker;
//import com.company.vapt.finding.service.FindingWorkspaceService;
//import com.company.vapt.finding.service.ReportExportService;
//import com.company.vapt.enrichment.service.EnrichmentResultPersistenceService;
//import com.company.vapt.user.repository.AppUserRepository;
//import com.company.vapt.ingestion.service.ImportBatchService;
//import com.company.vapt.ingestion.service.ReportRecordPersistenceService;
//import com.company.vapt.ingestion.domain.ImportStatus;
//import com.company.vapt.ingestion.domain.StageStatus;
//import com.company.vapt.ingestion.entity.ImportBatch;
//import com.company.vapt.ingestion.repository.ImportBatchRepository;
//import com.company.vapt.ingestion.repository.ImportBatchStageRepository;
//import com.company.vapt.ingestion.repository.ReportImportRecordRepository;
//import com.company.vapt.ingestion.entity.SourceFile;
//import com.company.vapt.ingestion.repository.SourceFileRepository;
//import jakarta.persistence.EntityManagerFactory;
//import io.micrometer.core.instrument.MeterRegistry;
//import org.hibernate.SessionFactory;
//import org.junit.jupiter.api.AfterAll;
//import org.junit.jupiter.api.AfterEach;
//import org.junit.jupiter.api.BeforeEach;
//import org.junit.jupiter.api.Test;
//import org.mockito.ArgumentCaptor;
//import org.slf4j.LoggerFactory;
//import org.springframework.beans.factory.annotation.Autowired;
//import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
//import org.springframework.boot.test.context.SpringBootTest;
//import org.springframework.mock.web.MockMultipartFile;
//import org.springframework.security.test.context.support.WithMockUser;
//import org.springframework.test.context.ActiveProfiles;
//import org.springframework.test.context.DynamicPropertyRegistry;
//import org.springframework.test.context.DynamicPropertySource;
//import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
//import org.springframework.test.web.servlet.MockMvc;
//import org.springframework.jdbc.core.JdbcTemplate;
//
//import java.io.IOException;
//import java.nio.file.Files;
//import java.nio.file.Path;
//import java.time.Instant;
//import java.util.ArrayList;
//import java.util.Comparator;
//import java.util.List;
//import java.util.Map;
//import java.util.UUID;
//import java.util.concurrent.atomic.AtomicBoolean;
//import java.util.concurrent.CountDownLatch;
//import java.util.concurrent.Executors;
//import java.util.concurrent.TimeUnit;
//import java.util.stream.Collectors;
//
//import static org.junit.jupiter.api.Assertions.*;
//import static org.mockito.ArgumentMatchers.any;
//import static org.mockito.Mockito.clearInvocations;
//import static org.mockito.Mockito.doAnswer;
//import static org.mockito.Mockito.times;
//import static org.mockito.Mockito.verify;
//import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
//import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
//import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
//import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
//import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
//import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
//import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
//import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
//import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
//
//@SpringBootTest
//@AutoConfigureMockMvc
//@ActiveProfiles("test")
//class ReportToCmdbEnrichmentIntegrationTest {
//        private static final String ADMIN = "admin@transunion.com";
//        private static final Path STORAGE_ROOT = createRoot();
//
//        private static Path createRoot() {
//                try {
//                        return Files.createTempDirectory("vapt-enrichment-it-");
//                } catch (IOException e) {
//                        throw new ExceptionInInitializerError(e);
//                }
//        }
//
//        @DynamicPropertySource
//        static void properties(DynamicPropertyRegistry registry) {
//                registry.add("vapt.storage.root-dir", () -> STORAGE_ROOT.toString());
//                registry.add("spring.datasource.url",
//                                () -> "jdbc:postgresql://localhost:5432/postgres");
//                registry.add("spring.datasource.username", () -> "postgres");
//                registry.add("spring.datasource.password", () -> "postgres");
//                registry.add("vapt.enrichment.hostname-normalization.suffixes", () -> "com,co.uk");
//        }
//
//        @AfterEach
//        void cleanStorageAndDatabase() throws IOException {
//                for (var type : ReportType.values()) {
//                        String p = type.name();
//                        jdbc.update("DELETE FROM " + p + "_rca");
//                        jdbc.update("DELETE FROM " + p + "_comment_revision");
//                        jdbc.update("DELETE FROM " + p + "_comment");
//                        jdbc.update("DELETE FROM " + p + "_remediation_action");
//                        jdbc.update("DELETE FROM " + p + "_reconciliation");
//                        jdbc.update("DELETE FROM " + p + "_finding_change");
//                        jdbc.update("DELETE FROM " + p + "_batch_presence");
//                        jdbc.update("DELETE FROM " + p + "_enrichment_lineage");
//                        jdbc.update("DELETE FROM " + p + "_stage");
//                        jdbc.update("DELETE FROM " + p + "_finding");
//                        jdbc.update("DELETE FROM import_" + p + "_batch_stage");
//                        jdbc.update("DELETE FROM import_" + p + "_batch");
//                }
//                jdbc.update("DELETE FROM asset_inventory");
//                jdbc.update("DELETE FROM application_inventory");
//                jdbc.update("DELETE FROM owner_email_mapping");
//                jdbc.update("DELETE FROM cmdb_import_batch");
//                jdbc.update("DELETE FROM audit_event");
//                removeTree(STORAGE_ROOT);
//        }
//
//        @AfterAll
//        static void cleanRoot() throws IOException {
//                removeTree(STORAGE_ROOT);
//                assertFalse(Files.exists(STORAGE_ROOT));
//        }
//
//        private static void removeTree(Path root) throws IOException {
//                if (!Files.exists(root))
//                        return;
//                try (var paths = Files.walk(root)) {
//                        paths.sorted(Comparator.reverseOrder()).forEach(path -> {
//                                try {
//                                        Files.deleteIfExists(path);
//                                } catch (IOException e) {
//                                        throw new RuntimeException("Could not clean test storage", e);
//                                }
//                        });
//                }
//        }
//
//        @Autowired
//        MockMvc mvc;
//        @Autowired
//        JdbcTemplate jdbc;
//        @Autowired
//        EntityManagerFactory entityManagerFactory;
//        @Autowired
//        CmdbManagementService cmdb;
//        @Autowired
//        CmdbVersionRepository versions;
//        @Autowired
//        ImportBatchRepository batches;
//        @Autowired
//        ImportBatchService batchService;
//        @Autowired
//        SourceFileRepository sourceFiles;
//        @Autowired
//        ReportRecordPersistenceService sourceWriter;
//        @Autowired
//        ReportImportRecordRepository reportRecords;
//        @Autowired
//        ImportBatchStageRepository stages;
//        @Autowired
//        EnrichmentRunRepository runs;
//        @Autowired
//        ReportRecordEnrichmentRepository enriched;
//        @Autowired
//        FindingRepository findings;
//        @Autowired
//        FindingCommentRepository comments;
//        @Autowired
//        FindingWorkspaceService findingWorkspace;
//        @Autowired
//        ReportExportService reportExport;
//        @Autowired
//        FindingReadRepository findingReads;
//        @Autowired
//        FindingEventRepository findingEvents;
//        @Autowired
//        EnrichmentRunCoordinator runCoordinator;
//        @Autowired
//        MeterRegistry meters;
//        @Autowired
//        AppUserRepository users;
//        @MockitoSpyBean
//        EnrichmentResultPersistenceService resultWriter;
//        @MockitoSpyBean
//        CmdbLookupIndexService lookupIndex;
//        @MockitoSpyBean
//        FindingReconciliationWorker reconciliationWorker;
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void reportsMissingCmdbDependencyThenImportsInternalGcpAndWizSequentiallyAfterActivation() throws Exception {
//                UUID ownerEmailMapping = importCmdb("OWNER_EMAIL_MAPPING",
//                                "Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org4,Org5,Org6\n");
//                UUID appInventory = importCmdb("APP_INVENTORY",
//                                "ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-1,Owner One,Owner Two\n");
//                UUID server = importCmdb("SERVER",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.1.2.3,web01.example.test,Portal,Prod,Alice,APP-1\n");
//                UUID network = importCmdb("NETWORK",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nnet01,10.1.2.4,net01.example.test,Network,Prod,Alice,APP-1\n");
//
//                long clientErrorsBefore = meters.find("api.request").tag("stage", "HTTP").tag("result", "CLIENT_ERROR")
//                                .timer() == null ? 0
//                                                : meters.find("api.request").tag("stage", "HTTP")
//                                                                .tag("result", "CLIENT_ERROR").timer().count();
//                Logger coordinatorLogger = (Logger) LoggerFactory.getLogger(EnrichmentRunCoordinator.class);
//                ListAppender<ILoggingEvent> failureLogs = new ListAppender<>();
//                failureLogs.start();
//                coordinatorLogger.addAppender(failureLogs);
//                List<String> failureCorrelations = new ArrayList<>();
//                try {
//                        for (String section : List.of("INTERNAL_VA_BRINQA", "gcp_va", "WIZ")) {
//                                String correlation = "missing-gcp-" + section + "-" + UUID.randomUUID();
//                                failureCorrelations.add(correlation);
//                                var failure = mvc.perform(multipart(
//                                                "/api/reports/" + canonicalReport(section) + "/imports")
//                                                .file(new MockMultipartFile("file", "report.csv", "text/csv",
//                                                                "UID,Targets,Display Name,Risk Rating\nMISSING-CMDB-1,10.1.2.3,Test,High\n"
//                                                                                .getBytes()))
//                                                .header("X-Correlation-ID", correlation).with(csrf()))
//                                                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
//                                                                .status().isUnprocessableEntity())
//                                                .andExpect(jsonPath("$.success").value(false))
//                                                .andExpect(jsonPath("$.error.code").value("CMDB_VERSION_MISSING"))
//                                                .andExpect(jsonPath("$.error.correlationId").value(correlation))
//                                                .andExpect(jsonPath("$.error.message")
//                                                                .value(org.hamcrest.Matchers.containsString("GCP")))
//                                                .andExpect(jsonPath("$.data.status").value("FAILED"))
//                                                .andReturn();
//                                UUID failedBatchId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
//                                                failure.getResponse().getContentAsString(), "$.data.id"));
//                                assertEquals(ImportStatus.FAILED,
//                                                batches.findById(failedBatchId).orElseThrow().getStatus());
//                                assertTrue(runFor(failedBatchId).getDiagnosticMessage().contains("GCP"));
//                        }
//                } finally {
//                        coordinatorLogger.detachAppender(failureLogs);
//                }
//                List<String> formattedFailureLogs = failureLogs.list.stream().map(ILoggingEvent::getFormattedMessage)
//                                .toList();
//                assertTrue(formattedFailureLogs.stream()
//                                .allMatch(line -> line.contains("diagnosticCode=CMDB_VERSION_MISSING")
//                                                && line.contains("missingDatasets=GCP")
//                                                && failureCorrelations.stream().anyMatch(line::contains)));
//                assertTrue(formattedFailureLogs.stream().noneMatch(line -> line.contains("MISSING-CMDB-1")));
//                assertEquals(clientErrorsBefore + 3, meters.find("api.request").tag("stage", "HTTP")
//                                .tag("result", "CLIENT_ERROR").timer().count());
//
//                UUID gcp = importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\ngcp01,10.1.2.5,gcp01.example.test,Cloud,Prod,Alice,APP-1\n");
//                UUID internalBatch = upload("INTERNAL_VA_BRINQA",
//                                "UID,Targets,Display Name,Risk Rating\nINTERNAL-OK,10.1.2.3\n",
//                                "sequential-internal-" + UUID.randomUUID());
//                UUID gcpBatch = upload("gcp_va", "UID,Targets,Display Name,Risk Rating\nGCP-OK,10.1.2.5\n",
//                                "sequential-gcp-" + UUID.randomUUID());
//                UUID wizBatch = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nWIZ-OK,10.1.2.5,Test,High\n",
//                                "sequential-wiz-" + UUID.randomUUID());
//
//                assertEquals(ImportStatus.COMMITTED, batches.findById(internalBatch).orElseThrow().getStatus());
//                assertEquals(ImportStatus.COMMITTED, batches.findById(gcpBatch).orElseThrow().getStatus());
//                assertEquals(ImportStatus.COMMITTED, batches.findById(wizBatch).orElseThrow().getStatus());
//                EnrichmentRun internalRun = runFor(internalBatch);
//                assertEquals(server, internalRun.getServerVersionId());
//                assertEquals(network, internalRun.getNetworkVersionId());
//                assertEquals(gcp, internalRun.getGcpVersionId());
//                assertEquals(ownerEmailMapping, internalRun.getOwnerEmailMappingVersionId());
//                assertEquals(appInventory, internalRun.getApplicationInventoryVersionId());
//                assertEquals(gcp, runFor(gcpBatch).getGcpVersionId());
//                assertEquals(gcp, runFor(wizBatch).getGcpVersionId());
//        }
//
//        @Test
//        @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
//        void persistsExactIpAndFqdnEnrichmentWithSourceAndVersionProvenance() throws Exception {
//                UUID ownerEmailMapping = importCmdb("OWNER_EMAIL_MAPPING",
//                                "Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org-4,Org-5,Org-6\n");
//                UUID gcp = importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\nweb01,10.1.2.3,web01.example.test,Portal,Prod,Alice,APP-1,Web One,External\n");
//                UUID app = importCmdb("APP_INVENTORY",
//                                "ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-1,Owner One,Owner Two\n");
//                String correlation = "enrichment-" + UUID.randomUUID();
//                String longResults = "PostgreSQL large-text round-trip marker ".repeat(1200);
//
//                UUID batch = upload("gcp_va",
//                                "UID,Targets,Display Name,Risk Rating,Severity,Results\nF-1,10.1.2.3,Finding One,High,High,\""
//                                                + longResults
//                                                + "\"\nF-2,web01.example.test,Finding Two,Medium,Medium,Short details\n",
//                                correlation);
//                EnrichmentRun run = runFor(batch);
//                assertEquals("COMPLETED", run.getStatus());
//                assertEquals(gcp, run.getGcpVersionId());
//                assertEquals(ownerEmailMapping, run.getOwnerEmailMappingVersionId());
//                assertEquals(app, run.getApplicationInventoryVersionId());
//                assertEquals(2, run.getProcessedRows());
//                assertEquals(2, run.getMatchedRows());
//                assertEquals(0, run.getUnmatchedRows());
//                assertEquals(0, run.getAmbiguousRows());
//                assertEquals(correlation, run.getCorrelationId());
//
//                List<ReportRecordEnrichment> rows = results(run.getId());
//                assertEquals(List.of("10.1.2.3", "web01.example.test"),
//                                rows.stream().map(ReportRecordEnrichment::getOriginalTarget).toList());
//                assertTrue(rows.stream().allMatch(row -> row.getTargetMatchStatus().equals("MATCHED")));
//                assertTrue(rows.stream().allMatch(row -> row.getOwnerResolutionStatus().equals("MATCHED")));
//                assertTrue(rows.stream().allMatch(row -> row.getApplicationResolutionStatus().equals("MATCHED")));
//                assertTrue(rows.stream().allMatch(row -> row.getMatchMethod().equals("EXACT_IP")
//                                || row.getMatchMethod().equals("EXACT_FQDN")));
//                assertTrue(rows.getFirst().getEnrichedValuesJson().contains("Public Facing Application"));
//                assertTrue(rows.getFirst().getEnrichedValuesJson().contains("alice@example.test"));
//                assertTrue(rows.getFirst().getEnrichedValuesJson().contains("Owner Two"));
//                assertTrue(jdbc.queryForObject(
//                                "select source_values from gcp_va_finding where last_seen_batch_id=? limit 1",
//                                String.class, batch)
//                                .contains("10.1.2.3"));
//                assertTrue(stages.findByBatchIdOrderByIdAsc(batch).stream().anyMatch(
//                                s -> s.getStage().equals("ENRICHING") && s.getStatus() == StageStatus.COMPLETED));
//                assertTrue(meters.find("import.cmdb_enrichment.stage").tag("stage", "PARALLEL_ENRICH")
//                                .tag("result", "SUCCESS").timer().count() > 0);
//                assertTrue(meters.find("import.enrichment.rows").tag("section", "gcp_va")
//                                .tag("result", "MATCHED").counter().count() >= 2);
//                assertEquals(1, runs
//                                .findByImportBatchIdOrderByStartedAtDesc(batch,
//                                                org.springframework.data.domain.PageRequest.of(0, 10))
//                                .getTotalElements());
//                mvc.perform(get("/api/reports/gcp_va/data").param("page", "0").param("size", "25")
//                                .param("sort", "riskRating").param("direction", "asc"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.content.length()").value(2))
//                                .andExpect(jsonPath("$.data.totalElements").value(2));
//                var persistedDataRow = findingReads.findCurrentPage("gcp_va", true, 1L,
//                                null, null, null, "High", null, null, null, null, "observedAt", "desc",
//                                org.springframework.data.domain.PageRequest.of(0, 25)).getContent().getFirst();
//                assertEquals(longResults, persistedDataRow.results(),
//                                "large PostgreSQL text value must round-trip without truncation");
//                assertNotNull(persistedDataRow.findingId(), "Finding key must round-trip through PostgreSQL");
//                assertNotNull(persistedDataRow.observedAt(),
//                                "Instant observation timestamp must round-trip through PostgreSQL");
//                mvc.perform(get("/api/reports/gcp_va/dashboard"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.openFindings").value(2))
//                                .andExpect(jsonPath("$.data.severities.High").value(1));
//                mvc.perform(get("/api/reports/gcp_va/comments/groups"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.content.length()").value(2));
//        }
//
//        @Test
//        @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
//        void pivotCountsDistinctPersistedFindingsAndDrillDownUsesMatchingServerFilters() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING",
//                                "Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org4,Org5,Org6\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.2.0.1,web01.test,Portal,Prod,Alice,APP-1\n");
//                importCmdb("SERVER",
//                                "Hostname,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nserver01,10.2.0.11,server01.test,Server,Prod,Alice,APP-11\n");
//                importCmdb("NETWORK",
//                                "Hostname,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nnet01,10.2.0.12,net01.test,Network,Prod,Alice,APP-12\n");
//                importCmdb("APP_INVENTORY",
//                                "ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-1,Owner One,Owner Two\n");
//                upload("WIZ", "UID,Targets,Display Name,Risk Rating,First found (UTC)\nW-1,10.2.0.1,Widget service finding one,Critical,2026-01-01T00:00:00Z\nW-2,10.2.0.1,Widget service finding two,High,2026-01-02T00:00:00Z\nW-3,10.2.0.1,Widget service finding three,Medium,2026-01-03T00:00:00Z\n",
//                                "pivot-" + UUID.randomUUID());
//                upload("INTERNAL_VA_BRINQA", "UID,Targets,Display Name,Risk Rating\nW-3,10.2.0.1,Widget,High\n",
//                                "same-uid-other-section-" + UUID.randomUUID());
//
//                var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
//                boolean statisticsWereEnabled = statistics.isStatisticsEnabled();
//                statistics.setStatisticsEnabled(true);
//                statistics.clear();
//                try {
//                        mvc.perform(get("/api/reports/wiz_va/data").param("size", "3"))
//                                        .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(3))
//                                        .andExpect(jsonPath("$.data.content.length()").value(3));
//                        assertTrue(statistics.getPrepareStatementCount() <= 8,
//                                        "A three-row Data page should batch lazy finding/source-record access instead of issuing per-row SELECTs; statements="
//                                                        + statistics.getPrepareStatementCount());
//                } finally {
//                        statistics.clear();
//                        statistics.setStatisticsEnabled(statisticsWereEnabled);
//                }
//
//                mvc.perform(get("/api/reports/wiz_va/comments/groups").param("size", "1"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].appTag").value("Widget service finding"))
//                                .andExpect(jsonPath("$.data.content[0].critical").value(1))
//                                .andExpect(jsonPath("$.data.content[0].high").value(1))
//                                .andExpect(jsonPath("$.data.content[0].medium").value(1))
//                                .andExpect(jsonPath("$.data.content[0].low").value(0))
//                                .andExpect(jsonPath("$.data.content[0].findingCount").value(3));
//
//                mvc.perform(get("/api/reports/wiz_va/comments/ips"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].ipAddress").value("10.2.0.1"))
//                                .andExpect(jsonPath("$.data.content[0].findingCount").value(3));
//                mvc.perform(get("/api/reports/wiz_va/comments/applications").param("ip", "10.2.0.1"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].applicationName").value("Portal"))
//                                .andExpect(jsonPath("$.data.content[0].findingCount").value(3));
//
//                mvc.perform(get("/api/reports/wiz_va/data").param("ip", "10.2.0.1")
//                                .param("application", "Portal").param("appTag", "Widget service finding")
//                                .param("riskRating", "Medium").param("size", "1"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content.length()").value(1))
//                                .andExpect(jsonPath("$.data.content[0].sourceUid").value("W-3"))
//                                .andExpect(jsonPath("$.data.content[0].riskRating").value("Medium"))
//                                .andExpect(jsonPath("$.data.content[0].sourceValues['First found (UTC)']")
//                                                .value("2026-01-03T00:00:00Z"));
//                mvc.perform(get("/api/reports/wiz_va/data").param("size", "1").param("sort", "riskRating")
//                                .param("direction", "asc"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(3))
//                                .andExpect(jsonPath("$.data.content.length()").value(1))
//                                .andExpect(jsonPath("$.data.content[0].sourceUid").value("W-1"))
//                                .andExpect(jsonPath("$.data.totalPages").value(3));
//                mvc.perform(get("/api/reports/wiz_va/data").param("size", "1").param("page", "1")
//                                .param("sort", "riskRating").param("direction", "asc"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(3))
//                                .andExpect(jsonPath("$.data.content[0].sourceUid").value("W-2"));
//                List<String> pagedFindingIds = new ArrayList<>();
//                for (int page = 0; page < 3; page++) {
//                        String response = mvc.perform(get("/api/reports/wiz_va/data").param("ip", "10.2.0.1")
//                                        .param("application", "Portal").param("sort", "applicationName")
//                                        .param("direction", "asc").param("page", String.valueOf(page))
//                                        .param("size", "1"))
//                                        .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(3))
//                                        .andExpect(jsonPath("$.data.totalPages").value(3))
//                                        .andExpect(jsonPath("$.data.content.length()").value(1))
//                                        .andReturn().getResponse().getContentAsString();
//                        pagedFindingIds.addAll(
//                                        com.jayway.jsonpath.JsonPath.read(response, "$.data.content[*].findingId"));
//                }
//                assertEquals(3, new java.util.HashSet<>(pagedFindingIds).size(),
//                                "Tied sort values must not duplicate a finding across pages");
//                assertEquals(findings.findByReportTypeAndSourceUidIn("wiz_va", List.of("W-1", "W-2", "W-3")).stream()
//                                .map(finding -> finding.getId().toString()).collect(Collectors.toSet()),
//                                new java.util.HashSet<>(pagedFindingIds),
//                                "Every matching finding must occur on exactly one page");
//                List<String> repeatedPageIds = new ArrayList<>();
//                for (int page = 0; page < 3; page++) {
//                        String response = mvc.perform(get("/api/reports/wiz_va/data").param("ip", "10.2.0.1")
//                                        .param("application", "Portal").param("sort", "applicationName")
//                                        .param("direction", "asc").param("page", String.valueOf(page))
//                                        .param("size", "1"))
//                                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
//                        repeatedPageIds.addAll(
//                                        com.jayway.jsonpath.JsonPath.read(response, "$.data.content[*].findingId"));
//                }
//                assertEquals(pagedFindingIds, repeatedPageIds,
//                                "Equal sort values must retain the same page order across requests");
//                mvc.perform(get("/api/reports/wiz_va/data").param("ip", "10.2.0.1")
//                                .param("application", "Portal").param("riskRating", "Medium").param("size", "1"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].sourceUid").value("W-3"));
//                mvc.perform(get("/api/reports/wiz_va/data").param("sort", "source_values"))
//                                .andExpect(status().isBadRequest());
//                UUID findingId = findings.findByReportTypeAndSourceUidIn("wiz_va", List.of("W-3")).getFirst().getId();
//                mvc.perform(post("/api/reports/wiz_va/comments").with(csrf())
//                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
//                                .content("{\"ipAddress\":\"10.2.0.1\",\"applicationName\":\"Portal\",\"appTag\":\"Widget service finding\",\"findingId\":\""
//                                                + findingId + "\",\"text\":\"Finding-specific note\"}"))
//                                .andExpect(status().isCreated())
//                                .andExpect(jsonPath("$.data.findingId").value(findingId.toString()))
//                                .andExpect(jsonPath("$.data.actorDisplayName").value("Manohar Kaloni"));
//                mvc.perform(get("/api/reports/wiz_va/data").param("appTag", "Widget service finding")
//                                .param("size", "10"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.content[?(@.sourceUid == 'W-3')].latestCommentText")
//                                                .value(org.hamcrest.Matchers.contains("Finding-specific note")))
//                                .andExpect(jsonPath(
//                                                "$.data.content[?(@.sourceUid == 'W-3')].latestCommentActorDisplayName")
//                                                .value(org.hamcrest.Matchers.contains("Manohar Kaloni")))
//                                .andExpect(jsonPath("$.data.content[?(@.sourceUid == 'W-3')].latestCommentCreatedAt")
//                                                .isNotEmpty());
//                mvc.perform(get("/api/reports/internal_va/data"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].sourceUid").value("W-3"))
//                                .andExpect(jsonPath("$.data.content[0].latestCommentText")
//                                                .value(org.hamcrest.Matchers.nullValue()))
//                                .andExpect(jsonPath("$.data.content[0].remediationAction")
//                                                .value(org.hamcrest.Matchers.nullValue()));
//                mvc.perform(get("/api/findings/" + findingId + "/comments"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].text").value("Finding-specific note"))
//                                .andExpect(jsonPath("$.data.content[0].actorDisplayName").value("Manohar Kaloni"));
//                mvc.perform(get("/api/reports/wiz_va/comments/groups").param("ip", "10.2.0.1")
//                                .param("application", "Portal"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.content[0].commentCount").value(1))
//                                .andExpect(jsonPath("$.data.content[0].latestCommentPreview")
//                                                .value("Finding-specific note"))
//                                .andExpect(jsonPath("$.data.content[0].latestCommentActorDisplayName")
//                                                .value("Manohar Kaloni"))
//                                .andExpect(jsonPath("$.data.content[0].latestCommentCreatedAt").isNotEmpty());
//                String commentId = comments
//                                .findByFindingIdOrderByCreatedAtDesc(findingId,
//                                                org.springframework.data.domain.PageRequest.of(0, 10))
//                                .getContent().getFirst().getId().toString();
//                mvc.perform(put("/api/findings/comments/" + commentId).with(csrf())
//                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
//                                .content("{\"text\":\"Updated finding-specific note\"}"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.text").value("Updated finding-specific note"));
//                mvc.perform(get("/api/findings/comments/" + commentId + "/history"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
//                                .andExpect(jsonPath("$.data[0].eventType").value("CREATED"))
//                                .andExpect(jsonPath("$.data[0].actorDisplayName").value("Manohar Kaloni"))
//                                .andExpect(jsonPath("$.data[0].text").value("Finding-specific note"))
//                                .andExpect(jsonPath("$.data[1].eventType").value("EDITED"))
//                                .andExpect(jsonPath("$.data[1].actorDisplayName").value("Manohar Kaloni"))
//                                .andExpect(jsonPath("$.data[1].text").value("Updated finding-specific note"));
//                mvc.perform(get("/api/reports/wiz_va/comments/groups").param("ip", "10.2.0.1")
//                                .param("application", "Portal"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.content[0].latestCommentPreview")
//                                                .value("Updated finding-specific note"));
//                mvc.perform(delete("/api/findings/comments/" + commentId).with(csrf()))
//                                .andExpect(status().isOk());
//                mvc.perform(get("/api/findings/" + findingId + "/comments"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
//                mvc.perform(get("/api/findings/comments/" + commentId + "/history"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(3))
//                                .andExpect(jsonPath("$.data[2].eventType").value("DELETED"));
//                mvc.perform(post("/api/findings/" + findingId + "/remediation").with(csrf())
//                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
//                                .content("{\"action\":\"REMEDIATED\"}"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.action").value("REMEDIATED"))
//                                .andExpect(jsonPath("$.data.actorUserId").isNotEmpty())
//                                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
//                                .andExpect(jsonPath("$.data.remediationOwner").doesNotExist());
//                mvc.perform(post("/api/findings/" + findingId + "/remediation").with(csrf())
//                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
//                                .content("{\"action\":\"REMEDIATION_DATE\",\"selectedDate\":\"2026-11-20\"}"))
//                                .andExpect(status().isOk());
//                mvc.perform(get("/api/reports/wiz_va/data").param("appTag", "Widget service finding")
//                                .param("size", "10"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(3))
//                                .andExpect(jsonPath("$.data.content[?(@.sourceUid == 'W-3')].remediationAction")
//                                                .value(org.hamcrest.Matchers.contains("REMEDIATED")))
//                                .andExpect(jsonPath("$.data.content[?(@.sourceUid == 'W-3')].remediationOwner")
//                                                .doesNotExist())
//                                .andExpect(jsonPath("$.data.content[?(@.sourceUid == 'W-3')].remediationDate")
//                                                .value(org.hamcrest.Matchers.contains("2026-11-20")))
//                                .andExpect(jsonPath("$.data.content[?(@.sourceUid == 'W-2')].remediationAction")
//                                                .value(org.hamcrest.Matchers.contains((Object) null)));
//                mvc.perform(get("/api/findings/" + findingId + "/history"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath(
//                                                "$.data[?(@.kind == 'REMEDIATION' && @.action == 'REMEDIATION_DATE')].actorDisplayName")
//                                                .value(org.hamcrest.Matchers.contains("Manohar Kaloni")))
//                                .andExpect(jsonPath(
//                                                "$.data[?(@.kind == 'REMEDIATION' && @.action == 'REMEDIATION_DATE')].detail")
//                                                .value(org.hamcrest.Matchers.contains("selectedDate=2026-11-20")));
//                mvc.perform(get("/api/reports/wiz_va/comments/groups").param("ip", "10.2.0.1")
//                                .param("application", "Portal"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.content[0].remediationSummary")
//                                                .value(org.hamcrest.Matchers.containsString("REMEDIATED (1)")))
//                                .andExpect(jsonPath("$.data.content[0].remediationSummary")
//                                                .value(org.hamcrest.Matchers.containsString("NOT STARTED (2)")))
//                                .andExpect(jsonPath("$.data.content[0].remediationSummary").value(org.hamcrest.Matchers
//                                                .containsString("Remediation Date: 2026-11-20 (1)")));
//        }
//
//        @Test
//        @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
//        void appSecDataUsesSeverityAndFindingIdAndRemainsAdminOnlyWithoutUserScopePolicy() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING",
//                                "Preferred Name,Associate's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org4,Org5,Org6\n");
//                upload("APPSEC_FINDINGS_PT",
//                                "Record Id,Primary Owner,Title,Severity,Detailed Finding Description\nREC-9,Alice,Finding title,High,Description text\nREC-10,Alice,Second title,Medium,Other description\n",
//                                "appsec-drill-" + UUID.randomUUID());
//
//                mvc.perform(get("/api/reports/appsec_findings_pt/data").param("severity", "High").param("size",
//                                "10"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].sourceUid").value("REC-9"))
//                                .andExpect(jsonPath("$.data.content[0].severity").value("High"))
//                                .andExpect(jsonPath("$.data.content[0].sourceValues['Record Id']").value("REC-9"));
//                String appSecFindingId = com.jayway.jsonpath.JsonPath.read(mvc
//                                .perform(get("/api/reports/appsec_findings_pt/data").param("severity", "High"))
//                                .andReturn().getResponse().getContentAsString(), "$.data.content[0].findingId");
//                mvc.perform(post("/api/findings/" + appSecFindingId + "/remediation").with(csrf())
//                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
//                                .content("{\"action\":\"REMEDIATED\"}"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.remediationOwner").doesNotExist());
//                mvc.perform(get("/api/reports/appsec_findings_pt/data").param("appTag", "REC-9")
//                                .param("riskRating", "High"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
//                mvc.perform(get("/api/reports/appsec_findings_pt/comments/groups").param("size", "10"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(2))
//                                .andExpect(jsonPath("$.data.content[?(@.appTag == 'REC-9')].high")
//                                                .value(org.hamcrest.Matchers.contains(1)))
//                                .andExpect(jsonPath("$.data.content[?(@.appTag == 'REC-10')].medium")
//                                                .value(org.hamcrest.Matchers.contains(1)));
//                String userEmail = "scope-check-" + UUID.randomUUID() + "@transunion.com";
//                users.save(new com.company.vapt.user.domain.AppUser(userEmail, "test-hash", "Scope Check", "USER",
//                                "ACTIVE"));
//                try {
//                        mvc.perform(get("/api/reports/appsec_findings_pt/data")
//                                        .with(user(userEmail).roles("USER")))
//                                        .andExpect(status().isForbidden());
//                } finally {
//                        users.findByEmail(userEmail).ifPresent(users::delete);
//                }
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void configuredHostnameFallbackUsesOnlyTheFirstFqdnLabel() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nabcd,10.2.0.1,,Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                UUID batch = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nW-1,www.abcd.com,Finding,High\n",
//                                "fallback-" + UUID.randomUUID());
//                ReportRecordEnrichment row = results(runFor(batch).getId()).getFirst();
//                assertEquals("www.abcd.com", row.getOriginalTarget());
//                assertEquals("UNMATCHED", row.getTargetMatchStatus());
//                assertNotEquals("CONFIGURED_FQDN_TO_HOST", row.getMatchMethod());
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void userDashboardAndFindingsHonorAssetScopeAndHideOutOfScopeIds() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.20.30.40,web01.test,TransUnion Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                UUID batch = upload("WIZ",
//                                "UID,Targets,Display Name,Risk Rating\nSCOPED-1,10.20.30.40,In scope,High\nOUTSIDE-1,198.51.100.9,Out of scope,High\n",
//                                "scope-" + UUID.randomUUID());
//                assertEquals(ImportStatus.COMMITTED, batches.findById(batch).orElseThrow().getStatus());
//                UUID outsideFinding = findings.findByReportTypeAndSourceUidIn("wiz_va", List.of("OUTSIDE-1"))
//                                .getFirst().getId();
//                var user = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
//                                .user("app.owner@transunion.com").roles("USER");
//                mvc.perform(get("/api/reports/wiz_va/data").with(user))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].sourceUid").value("SCOPED-1"));
//                mvc.perform(get("/api/reports/wiz_va/data").with(user).param("ip", "198.51.100.9")
//                                .param("sort", "ipAddress").param("direction", "desc").param("page", "0")
//                                .param("size", "1"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0))
//                                .andExpect(jsonPath("$.data.content.length()").value(0));
//                mvc.perform(get("/api/reports/wiz_va/data").with(user).param("page", "10").param("size", "1"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content.length()").value(0));
//                mvc.perform(get("/api/reports/wiz_va/comments/ips").with(user))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].ipAddress").value("10.20.30.40"));
//                mvc.perform(get("/api/reports/wiz_va/comments/applications").with(user).param("ip",
//                                "198.51.100.9"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
//                mvc.perform(get("/api/reports/wiz_va/comments/groups").with(user)
//                                .param("ip", "198.51.100.9").param("application", "Out of Scope App"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
//                mvc.perform(get("/api/findings/" + outsideFinding + "/comments").with(user))
//                                .andExpect(status().isNotFound());
//                mvc.perform(get("/api/reports/wiz_va/dashboard").with(user))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.openFindings").value(1));
//                mvc.perform(get("/api/findings/" + outsideFinding + "/history").with(user))
//                                .andExpect(status().isNotFound());
//        }
//
//        @Test
//        @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
//        void latestReportAutomaticallyClosesMissingFindingsAndSupportsAsOfAndRca() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.20.30.40,web01.test,TransUnion Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                upload("WIZ", "UID,Targets,Display Name,Risk Rating\nLIFE-1,10.20.30.40,Life,High\n",
//                                "life-first-" + UUID.randomUUID());
//                Instant beforeClose = Instant.now();
//                UUID snapshot = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nOTHER-1,10.20.30.40,Other,High\n",
//                                "life-snapshot-" + UUID.randomUUID());
//                UUID findingId = findings.findByReportTypeAndSourceUidIn("wiz_va", List.of("LIFE-1")).getFirst()
//                                .getId();
//                assertEquals(1L, jdbc.queryForObject(
//                                "select count(*) from wiz_va_batch_presence where finding_id=? and classification='MISSING_FROM_COMPLETE_SNAPSHOT'",
//                                Long.class, findingId));
//                assertTrue(batches.findById(snapshot).orElseThrow().isCompleteSnapshot());
//                assertEquals("CLOSED", findings.findById(findingId).orElseThrow().getLifecycleState(),
//                                "Findings absent from the latest uploaded report close automatically");
//
//                Instant afterClose = findings.findById(findingId).orElseThrow().getClosedAt().plusMillis(1);
//                var auth = new org.springframework.security.authentication.TestingAuthenticationToken(
//                                "manohar.kaloni@transunion.com", "", "ROLE_ADMIN");
//                var before = findingWorkspace.history("wiz_va", auth, beforeClose, 0, 100).content().stream()
//                                .filter(row -> "LIFE-1".equals(row.sourceUid())).findFirst().orElseThrow();
//                var after = findingWorkspace.history("wiz_va", auth, afterClose, 0, 100).content().stream()
//                                .filter(row -> "LIFE-1".equals(row.sourceUid())).findFirst().orElseThrow();
//                assertEquals("OPEN", before.lifecycleState());
//                assertEquals("CLOSED", after.lifecycleState());
//
//                var dashboard = findingWorkspace.dashboard("wiz_va", auth, null, null, null, null, null, null, null);
//                assertEquals(1L, dashboard.openFindings());
//                assertEquals(1L, dashboard.closedFindings());
//                assertEquals(dashboard.openFindings(), dashboard.riskRating().values().stream().mapToLong(Long::longValue).sum());
//                assertEquals(dashboard.openFindings(), dashboard.complianceStatus().values().stream().mapToLong(Long::longValue).sum());
//                assertEquals(dashboard.openFindings(), dashboard.applications().values().stream().mapToLong(Long::longValue).sum());
//                assertEquals(dashboard.openFindings(), dashboard.appTags().values().stream().mapToLong(Long::longValue).sum());
//                assertEquals(dashboard.openFindings(), dashboard.environments().values().stream().mapToLong(Long::longValue).sum());
//                assertEquals(dashboard.openFindings(), dashboard.riskScores().values().stream().mapToLong(Long::longValue).sum());
//                assertEquals(dashboard.openFindings(), dashboard.severities().values().stream().mapToLong(Long::longValue).sum());
//                assertEquals(dashboard.openFindings(), dashboard.assets().values().stream().mapToLong(Long::longValue).sum());
//                assertEquals(dashboard.openFindings(), dashboard.publicFacingApplications().values().stream().mapToLong(Long::longValue).sum());
//
//                UUID reopenedBatch = upload("WIZ",
//                                "UID,Targets,Display Name,Risk Rating\nLIFE-1,10.20.30.40,Life reopened,High\n",
//                                "life-reopen-" + UUID.randomUUID());
//                String reopenedClassification = jdbc.queryForObject(
//                                "select classification from wiz_va_batch_presence where batch_id=? and finding_id=?",
//                                String.class, reopenedBatch, findingId);
//                assertEquals("REOPENED", reopenedClassification);
//                assertEquals("OPEN", findings.findById(findingId).orElseThrow().getLifecycleState());
//                mvc.perform(post("/api/findings/" + findingId + "/rca").with(csrf())
//                                .contentType("application/json")
//                                .content("{\"narrative\":\"Patch rollout did not cover the secondary node\"}"))
//                                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("PENDING"));
//                UUID rcaId = jdbc.queryForObject("select id from wiz_va_rca where finding_id=?", UUID.class,
//                                findingId);
//                mvc.perform(post("/api/admin/findings/" + findingId + "/rca/" + rcaId + "/review").with(csrf())
//                                .contentType("application/json").content("{\"approve\":true,\"note\":\"Reviewed\"}"))
//                                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void firstUploadIsBaselineAndLatestUploadClosesFindingsThatAreMissing() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.20.30.41,web01.test,TransUnion Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//
//                UUID baseline = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nBASE-1,10.20.30.41,Base,High\n",
//                                "baseline-" + UUID.randomUUID());
//                UUID latest = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nOTHER-1,10.20.30.41,Other,High\n",
//                                "latest-" + UUID.randomUUID());
//                UUID findingId = findings.findByReportTypeAndSourceUidIn("wiz_va", List.of("BASE-1")).getFirst()
//                                .getId();
//
//                assertEquals("BASELINE", jdbc.queryForObject(
//                                "select classification from wiz_va_batch_presence where batch_id=? and finding_id=?",
//                                String.class, baseline, findingId));
//                assertEquals(1L, jdbc.queryForObject(
//                                "select count(*) from wiz_va_batch_presence where batch_id=? and classification='MISSING_FROM_COMPLETE_SNAPSHOT'",
//                                Long.class, latest));
//                assertEquals(1L, jdbc.queryForObject(
//                                "select count(*) from wiz_va_batch_presence where finding_id=? and classification='MISSING_FROM_COMPLETE_SNAPSHOT'",
//                                Long.class, findingId));
//                assertTrue(batches.findById(latest).orElseThrow().isCompleteSnapshot());
//                assertEquals("CLOSED", findings.findById(findingId).orElseThrow().getLifecycleState());
//        }
//
//        @Test
//        @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
//        void excelExportKeepsFormulaLikeReportCellsAsTextAndUsesRequiredSheetOrder() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.20.30.40,web01.test,TransUnion Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                upload("WIZ", "UID,Targets,Display Name,Risk Rating,Results\nXLS-1,10.20.30.40,Test,High, =HYPERLINK(\\\"https://invalid.example\\\")\n",
//                                "xlsx-safe-" + UUID.randomUUID());
//                var auth = new org.springframework.security.authentication.TestingAuthenticationToken(
//                                "manohar.kaloni@transunion.com", "", "ROLE_ADMIN");
//                java.nio.file.Path file = Files.createTempFile("vapt-formula-check-", ".xlsx");
//                try {
//                        try (var output = Files.newOutputStream(file)) {
//                                reportExport.writeExcel("wiz_va", auth,
//                                                new ReportExportService.Filters(null, null, null,
//                                                                null, null, null, null),
//                                                output);
//                        }
//                        try (var workbook = new XSSFWorkbook(Files.newInputStream(file))) {
//                                assertEquals(List.of("Pivot", "Comments", "Data"),
//                                                java.util.stream.IntStream.range(0, workbook.getNumberOfSheets())
//                                                                .mapToObj(workbook::getSheetName).toList());
//                                var value = workbook.getSheet("Data").getRow(1).getCell(8);
//                                assertEquals(CellType.STRING, value.getCellType());
//                                assertTrue(value.getStringCellValue().startsWith("' =HYPERLINK("));
//                        }
//                } finally {
//                        Files.deleteIfExists(file);
//                }
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void resolvesAgreedMiddleSegmentHostAndEnrichesAllLinkedDatasets() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING",
//                                "Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org-4,Org-5,Org-6\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.13.0.1,,Portal,Production,Alice,APP-13\n");
//                importCmdb("APP_INVENTORY",
//                                "ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-13,Owner One,Owner Two\n");
//
//                UUID batch = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nH-1,company.web01.com,Host,High\n",
//                                "middle-host-" + UUID.randomUUID());
//                ReportRecordEnrichment row = results(runFor(batch).getId()).getFirst();
//
//                assertEquals("company.web01.com", row.getOriginalTarget());
//                assertEquals("UNMATCHED", row.getTargetMatchStatus());
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void recordsUnmatchedBlankAndAmbiguousAssetsAsUnidentified() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nOwner,owner@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.9.0.1,one.example.test,One,Prod,Owner,APP-1\nweb02,10.9.0.1,two.example.test,Two,Prod,Owner,APP-2\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\nAPP-2\n");
//                UUID batch = upload("verizon_gcp_pt",
//                                "UID,Targets,Display Name,Risk Rating\nG-1,10.9.0.1,A,High\nG-2,192.0.2.44,B,High\nG-3,,C,High\n",
//                                "unmatched-" + UUID.randomUUID());
//                EnrichmentRun run = runFor(batch);
//                List<ReportRecordEnrichment> rows = results(run.getId());
//                assertEquals(1, run.getAmbiguousRows());
//                assertEquals(2, run.getUnmatchedRows());
//                assertEquals("AMBIGUOUS", rows.get(0).getTargetMatchStatus());
//                assertEquals("MULTIPLE_ASSET_MATCHES", rows.get(0).getMatchReason());
//                assertTrue(rows.get(0).getCandidateDetailsJson().contains("serverCandidateSourceRows"));
//                assertEquals("Unidentified", rows.get(0).getApplicationDisplay());
//                assertEquals("UNMATCHED", rows.get(1).getTargetMatchStatus());
//                assertEquals("NO_ASSET_MATCH", rows.get(1).getMatchReason());
//                assertEquals("Unidentified", rows.get(1).getApplicationDisplay());
//                assertEquals("MISSING_TARGET", rows.get(2).getMatchReason());
//                assertEquals("Unidentified", rows.get(2).getApplicationDisplay());
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void keepsOwnerAndApplicationAmbiguitySeparateFromAssetMatch() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING",
//                                "Preferred Name,Associated's Email,CM4\nShared,a@example.test,One\nShared,b@example.test,Two\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.3.0.1,web01.test,Portal,Prod,Shared,APP-D\n");
//                importCmdb("APP_INVENTORY", "ApplicationId,Plan Application Owner 1\nAPP-D,Owner A\nAPP-D,Owner B\n");
//                UUID batch = upload("gcp_va", "UID,Targets,Display Name,Risk Rating\nD-1,10.3.0.1,Dup,High\n",
//                                "ambiguous-" + UUID.randomUUID());
//                ReportRecordEnrichment row = results(runFor(batch).getId()).getFirst();
//                assertEquals("MATCHED", row.getTargetMatchStatus());
//                assertEquals("AMBIGUOUS", row.getOwnerResolutionStatus());
//                assertEquals("AMBIGUOUS", row.getApplicationResolutionStatus());
//                assertFalse(row.getEnrichedValuesJson().contains("a@example.test"));
//                assertFalse(row.getEnrichedValuesJson().contains("Owner A"));
//                assertTrue(row.getCandidateDetailsJson().contains("ownerCandidateSourceRows"));
//                assertTrue(row.getCandidateDetailsJson().contains("applicationCandidateSourceRows"));
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void keepsMissingOwnerAndApplicationReferencesExplicit() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nOther,other@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.4.0.1,web01.test,Portal,Prod,Missing Owner,APP-MISSING\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-OTHER\n");
//                UUID batch = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nM-1,10.4.0.1,Miss,High\n",
//                                "missing-ref-" + UUID.randomUUID());
//                ReportRecordEnrichment row = results(runFor(batch).getId()).getFirst();
//                assertEquals("MATCHED", row.getTargetMatchStatus());
//                assertEquals("UNMATCHED", row.getOwnerResolutionStatus());
//                assertEquals("UNMATCHED", row.getApplicationResolutionStatus());
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void preservesOldActiveReportWhenAnActiveCmdbVersionIsMissing() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.5.0.1,web01.test,Portal,Prod,Alice,APP-1\n");
//                UUID appVersion = importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                UUID activeBatch = upload("gcp_va",
//                                "UID,Targets,Display Name,Risk Rating\nACTIVE-1,10.5.0.1,Active,High\n",
//                                "active-" + UUID.randomUUID());
//                assertEquals(activeBatch,
//                                batches.findByReportTypeAndActiveTrue("gcp_va").orElseThrow().getId());
//
//                CmdbVersion version = versions.findById(appVersion).orElseThrow();
//                version.deactivate();
//                versions.save(version);
//
//                UUID failed = upload("gcp_va", "UID,Targets,Display Name,Risk Rating\nNEW-1,10.5.0.1,New,High\n",
//                                "missing-cmdb-" + UUID.randomUUID());
//                assertEquals(ImportStatus.FAILED, batches.findById(failed).orElseThrow().getStatus());
//                assertEquals(activeBatch,
//                                batches.findByReportTypeAndActiveTrue("gcp_va").orElseThrow().getId());
//                EnrichmentRun failure = runs.findByImportBatchIdOrderByStartedAtDesc(failed,
//                                org.springframework.data.domain.PageRequest.of(0, 1)).getContent().getFirst();
//                assertEquals("FAILED", failure.getStatus());
//                assertEquals("CMDB_VERSION_MISSING", failure.getDiagnosticCode());
//                assertNull(failure.getApplicationInventoryVersionId());
//                assertEquals(0, reportRecords.countByImportBatchId(failed));
//                assertEquals(1, jdbc.queryForObject(
//                                "SELECT COUNT(*) FROM audit_event WHERE action = ? AND target_id = ?",
//                                Integer.class, "REPORT_ENRICHMENT_FAILED", failure.getId().toString()));
//                assertTrue(meters.find("import.enrichment.runs").tag("section", "gcp_va")
//                                .tag("result", "FAILURE").counter().count() > 0);
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void backfillsCommittedBatchAndRerunKeepsPriorRunAndVersion() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.6.0.1,web01.test,Old Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId,Plan Application Owner 1\nAPP-1,Old Owner\n");
//                ImportBatch historical = committedBatchWithoutEnrichment();
//
//                UUID firstRunId = startBackfill(historical.getId(), false);
//                EnrichmentRun first = runs.findById(firstRunId).orElseThrow();
//                assertEquals("COMPLETED", first.getStatus());
//                assertTrue(results(firstRunId).getFirst().getEnrichedValuesJson().contains("Old Portal"));
//
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.6.0.1,web01.test,New Portal,Prod,Alice,APP-1\n");
//                UUID secondRunId = startBackfill(historical.getId(), true);
//                EnrichmentRun second = runs.findById(secondRunId).orElseThrow();
//                assertNotEquals(firstRunId, secondRunId);
//                assertNotEquals(first.getGcpVersionId(), second.getGcpVersionId());
//                assertTrue(results(firstRunId).getFirst().getEnrichedValuesJson().contains("Old Portal"));
//                assertTrue(results(secondRunId).getFirst().getEnrichedValuesJson().contains("New Portal"));
//                assertEquals(2, runs.findByImportBatchIdOrderByStartedAtDesc(historical.getId(),
//                                org.springframework.data.domain.PageRequest.of(0, 10)).getTotalElements());
//                assertEquals(ImportStatus.COMMITTED, batches.findById(historical.getId()).orElseThrow().getStatus());
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void exposesRunProvenanceAndPaginatedStatusFilteredResults() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                UUID gcp = importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.12.0.1,web01.test,Portal,Prod,Alice,APP-1\n");
//                UUID app = importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                UUID batch = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nP-1,10.12.0.1\nP-2,192.0.2.12\n",
//                                "api-" + UUID.randomUUID());
//                EnrichmentRun run = runFor(batch);
//
//                mvc.perform(get("/api/reports/wiz_va/imports/" + batch + "/enrichments")
//                                .param("page", "0").param("size", "1"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.content.length()").value(1))
//                                .andExpect(jsonPath("$.data.content[0].id").value(run.getId().toString()))
//                                .andExpect(jsonPath("$.data.totalElements").value(1));
//
//                mvc.perform(get("/api/admin/enrichments/" + run.getId()))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
//                                .andExpect(jsonPath("$.data.gcpVersionId").value(gcp.toString()))
//                                .andExpect(jsonPath("$.data.applicationInventoryVersionId").value(app.toString()))
//                                .andExpect(jsonPath("$.data.processedRows").value(2));
//
//                mvc.perform(get("/api/admin/enrichments/" + run.getId() + "/results")
//                                .param("page", "0").param("size", "1"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.content.length()").value(1))
//                                .andExpect(jsonPath("$.data.totalElements").value(2))
//                                .andExpect(jsonPath("$.data.content[0].targetMatchStatus").value("MATCHED"));
//
//                mvc.perform(get("/api/admin/enrichments/" + run.getId() + "/results")
//                                .param("status", "unmatched"))
//                                .andExpect(status().isOk())
//                                .andExpect(jsonPath("$.data.totalElements").value(1))
//                                .andExpect(jsonPath("$.data.content[0].targetMatchStatus").value("UNMATCHED"));
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void createsSectionScopedFindingsAndRetainsRepeatedImportObservations() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("SERVER",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.14.0.1,web01.test,Portal,Prod,Alice,APP-14\n");
//                importCmdb("NETWORK",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nnet01,10.14.0.2,net01.test,Network,Prod,Alice,APP-14\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\ngcp01,10.14.0.3,gcp01.test,Cloud,Prod,Alice,APP-14\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-14\n");
//                UUID first = upload("gcp_va",
//                                "UID,Targets,Display Name,Risk Rating\nSHARED-UID,10.14.0.1,Shared,High\n",
//                                "identity-1-" + UUID.randomUUID());
//                UUID otherSection = upload("INTERNAL_VA_BRINQA",
//                                "UID,Targets,Display Name,Risk Rating\nSHARED-UID,10.14.0.1,Shared internal,High\n",
//                                "identity-2-" + UUID.randomUUID());
//                UUID repeated = upload("gcp_va",
//                                "UID,Targets,Display Name,Risk Rating\nSHARED-UID,10.14.0.1,Shared changed,High\n",
//                                "identity-3-" + UUID.randomUUID());
//
//                assertEquals(1, findings.countByReportType("gcp_va"));
//                assertEquals(1, findings.countByReportType("internal_va"));
//                assertEquals("BASELINE", jdbc.queryForObject(
//                                "select classification from gcp_va_batch_presence where batch_id=?",
//                                String.class, first));
//                assertNotNull(jdbc.queryForObject(
//                                "select enrichment_run_id from gcp_va_finding where last_seen_batch_id=? or first_seen_batch_id=?",
//                                UUID.class, first, first),
//                                "finding must retain the exact CMDB enrichment run");
//                UUID findingId = findings.findByReportTypeAndSourceUidIn("gcp_va", List.of("SHARED-UID")).getFirst()
//                                .getId();
//                assertEquals(findingId, jdbc.queryForObject(
//                                "select finding_id from gcp_va_enrichment_lineage where batch_id=? limit 1",
//                                UUID.class, first), "per-record enrichment lineage must reference its finding");
//                assertEquals(1L, jdbc.queryForObject("select count(*) from gcp_va_batch_presence where batch_id=?",
//                                Long.class, repeated));
//                assertEquals("BASELINE", jdbc.queryForObject(
//                                "select classification from internal_va_batch_presence where batch_id=?",
//                                String.class, otherSection));
//                assertEquals("CARRIED", jdbc.queryForObject(
//                                "select classification from gcp_va_batch_presence where batch_id=?",
//                                String.class, repeated));
//                assertEquals(1, findingEvents.countByImportBatchId(first));
//                assertEquals(1, findingEvents.countByImportBatchId(repeated));
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void failedReconciliationKeepsThePreviousActiveReportBatch() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.15.0.1,web01.test,Portal,Prod,Alice,APP-15\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-15\n");
//                UUID active = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nACTIVE-UID,10.15.0.1,Active,High\n",
//                                "active-recon-" + UUID.randomUUID());
//                doAnswer(call -> {
//                        throw new IllegalStateException("forced reconciliation failure");
//                })
//                                .when(reconciliationWorker).process(any(UUID.class));
//                UUID failed = upload("WIZ", "UID,Targets,Display Name,Risk Rating\nFAILED-UID,10.15.0.1,Failed,High\n",
//                                "failed-recon-" + UUID.randomUUID());
//                assertEquals(ImportStatus.RECONCILING, batches.findById(failed).orElseThrow().getStatus());
//                assertEquals(1, reportRecords.countByImportBatchId(failed),
//                                "staged rows must remain available for resume");
//                assertEquals(active, batches.findByReportTypeAndActiveTrue("wiz_va").orElseThrow().getId());
//        }
//
//        @Test
//        void concurrentSameSectionImportsSerializeFindingCreation() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.16.0.1,web01.test,Portal,Prod,Alice,APP-16\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-16\n");
//                var executor = Executors.newFixedThreadPool(2);
//                CountDownLatch ready = new CountDownLatch(2);
//                CountDownLatch start = new CountDownLatch(1);
//                try {
//                        var first = executor.submit(() -> uploadConcurrent("WIZ", "C-1", UUID.randomUUID().toString(),
//                                        ready, start));
//                        var second = executor.submit(() -> uploadConcurrent("WIZ", "C-1", UUID.randomUUID().toString(),
//                                        ready, start));
//                        assertTrue(ready.await(20, TimeUnit.SECONDS), "Both concurrent upload workers should be ready");
//                        start.countDown();
//                        UUID firstBatch = first.get(60, TimeUnit.SECONDS);
//                        UUID secondBatch = second.get(60, TimeUnit.SECONDS);
//                        assertNotEquals(firstBatch, secondBatch);
//                        assertEquals(1, findings.countByReportType("wiz_va"));
//                        List<String> classifications = new ArrayList<>();
//                        classifications.add(jdbc.queryForObject(
//                                        "select classification from wiz_va_batch_presence where batch_id=?",
//                                        String.class, firstBatch));
//                        classifications.add(jdbc.queryForObject(
//                                        "select classification from wiz_va_batch_presence where batch_id=?",
//                                        String.class, secondBatch));
//                        assertEquals(2, classifications.size());
//                        assertEquals(1, classifications.stream().filter(c -> c.equals("BASELINE")).count());
//                        assertEquals(1, classifications.stream().filter(c -> c.equals("CARRIED")).count());
//                } finally {
//                        executor.shutdownNow();
//                }
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void usesCapturedVersionWhenCmdbActivatesDuringRun() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                UUID oldServer = importCmdb("SERVER",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.7.0.1,web01.test,Old Snapshot,Prod,Alice,APP-1\n");
//                UUID newServer = importCmdb("SERVER",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.7.0.1,web01.test,New Snapshot,Prod,Alice,APP-1\n");
//                importCmdb("NETWORK",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nnet01,10.7.0.2,net01.test,Network,Prod,Alice,APP-1\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\ngcp01,10.7.0.3,gcp01.test,Cloud,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                cmdb.activate("SERVER", oldServer, ADMIN);
//                AtomicBoolean switched = new AtomicBoolean();
//                doAnswer(call -> {
//                        UUID pinned = call.getArgument(0);
//                        if (oldServer.equals(pinned) && switched.compareAndSet(false, true))
//                                cmdb.activate("SERVER", newServer, ADMIN);
//                        return call.callRealMethod();
//                }).when(lookupIndex).ensureIndexed(any(UUID.class));
//
//                UUID batch = upload("INTERNAL_VA_BRINQA",
//                                "UID,Targets,Display Name,Risk Rating\nI-1,10.7.0.1,Snap,High\n",
//                                "snapshot-" + UUID.randomUUID());
//                EnrichmentRun run = runFor(batch);
//                assertTrue(switched.get());
//                assertEquals(oldServer, run.getServerVersionId());
//                assertTrue(results(run.getId()).getFirst().getEnrichedValuesJson().contains("Old Snapshot"));
//                assertEquals(newServer, versions
//                                .findFirstByDatasetKeyAndStageAndStatusOrderByCreatedAtDesc("SERVER", "ACTIVE", "READY")
//                                .orElseThrow().getId());
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void keepsGdpAndBrinqaRunsIndependentAndAppSecHasNoEnrichmentRun() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("SERVER",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.8.0.1,web01.test,Portal,Prod,Alice,APP-1\n");
//                importCmdb("NETWORK",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nnet01,10.8.0.2,net01.test,Network,Prod,Alice,APP-1\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.8.0.1,web01.test,Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                UUID gcp = upload("gcp_va", "UID,Targets,Display Name,Risk Rating\nSAME-UID,10.8.0.1,Same,High\n",
//                                "gcp-" + UUID.randomUUID());
//                UUID brinqa = upload("INTERNAL_VA_BRINQA",
//                                "UID,Targets,Display Name,Risk Rating\nSAME-UID,10.8.0.1,Same internal,High\n",
//                                "brinqa-" + UUID.randomUUID());
//                assertEquals(1, runFor(gcp).getProcessedRows());
//                assertEquals(1, runFor(brinqa).getProcessedRows());
//                UUID appsec = upload("APPSEC_FINDINGS_PT", "Record Id,Primary Owner,Title\nR-1,Alice,Finding\n",
//                                "appsec-" + UUID.randomUUID());
//                assertEquals(ImportStatus.COMMITTED, batches.findById(appsec).orElseThrow().getStatus());
//                assertEquals(1, runs.findByImportBatchIdOrderByStartedAtDesc(appsec,
//                                org.springframework.data.domain.PageRequest.of(0, 10)).getTotalElements());
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void processesLargeReportInBoundedEnrichmentChunks() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.10.0.1,web01.test,Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                StringBuilder csv = new StringBuilder("UID,Targets,Display Name,Risk Rating\n");
//                for (int i = 0; i < 601; i++)
//                        csv.append("L-").append(i).append(",10.10.0.1,Load,High\n");
//                clearInvocations(resultWriter);
//                UUID batch = upload("WIZ", csv.toString(), "large-" + UUID.randomUUID());
//                EnrichmentRun run = runFor(batch);
//                assertEquals(601, run.getProcessedRows());
//                assertEquals(601, enriched.count());
//                assertEquals(601, results(run.getId()).size());
//        }
//
//        @Test
//        @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
//        void synthetic100kFindingsExerciseIngestionPaginationDashboardAndExport() throws Exception {
//                org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("vapt.run-scale-test"),
//                                "Run explicitly with -Dvapt.run-scale-test=true; excluded from normal functional suite");
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.20.30.40,web01.test,TransUnion Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                StringBuilder csv = new StringBuilder(12_000_000)
//                                .append("UID,Targets,Risk Rating,Compliance Status,Severity,Results,AppTag\n");
//                for (int i = 0; i < 100_000; i++)
//                        csv.append("SYNTH-").append(i).append(
//                                        ",10.20.30.40,High,Open,High,Synthetic safe test finding,Portal\\API\n");
//                var auth = new org.springframework.security.authentication.TestingAuthenticationToken(
//                                "manohar.kaloni@transunion.com", "", "ROLE_ADMIN");
//                long started = System.nanoTime();
//                UUID batch = upload("WIZ", csv.toString(), "scale-" + UUID.randomUUID());
//                long ingestMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
//                assertEquals(ImportStatus.COMMITTED, batches.findById(batch).orElseThrow().getStatus());
//                assertEquals(100_000, findings.countByReportType("wiz_va"));
//
//                started = System.nanoTime();
//                var page0 = findingWorkspace.data("WIZ", auth, 0, 100, "observedAt", "desc", null, null, null, null,
//                                null, null, null);
//                var pageLast = findingWorkspace.data("WIZ", auth, 999, 100, "observedAt", "desc", null, null, null,
//                                null, null, null, null);
//                long paginationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
//                assertEquals(100_000, page0.totalElements());
//                assertEquals(100, page0.content().size());
//                assertEquals(100_000, pageLast.totalElements());
//                assertEquals(100, pageLast.content().size());
//
//                started = System.nanoTime();
//                var dashboard = findingWorkspace.dashboard("WIZ", auth, null, null, null, null, null, null, null);
//                long dashboardMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
//                assertEquals(100_000, dashboard.openFindings());
//                assertEquals(100_000, dashboard.riskRating().get("High"));
//
//                java.nio.file.Path exported = Files.createTempFile("vapt-synthetic-100k-", ".xlsx");
//                long exportMs;
//                try {
//                        started = System.nanoTime();
//                        try (var out = Files.newOutputStream(exported)) {
//                                reportExport.writeExcel("wiz_va", auth,
//                                                new ReportExportService.Filters(null, null, null,
//                                                                null, null, null, null),
//                                                out);
//                        }
//                        exportMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
//                        try (var zip = new java.util.zip.ZipFile(exported.toFile())) {
//                                String workbookXml = new String(
//                                                zip.getInputStream(zip.getEntry("xl/workbook.xml")).readAllBytes(),
//                                                java.nio.charset.StandardCharsets.UTF_8);
//                                int pivot = workbookXml.indexOf("name=\"Pivot\"");
//                                int comments = workbookXml.indexOf("name=\"Comments\"");
//                                int data = workbookXml.indexOf("name=\"Data\"");
//                                assertTrue(pivot >= 0 && comments > pivot && data > comments,
//                                                "Export sheet order must be Pivot, Comments, Data");
//                                assertEquals(100_001, countToken(
//                                                zip.getInputStream(zip.getEntry("xl/worksheets/sheet3.xml")), "<row "));
//                        }
//                        System.out.printf(java.util.Locale.ROOT,
//                                        "SCALE 100k: ingestion=%dms pagination(first+last 100 rows)=%dms dashboard=%dms xlsxExport=%dms xlsxBytes=%d%n",
//                                        ingestMs, paginationMs, dashboardMs, exportMs, Files.size(exported));
//                } finally {
//                        Files.deleteIfExists(exported);
//                }
//        }
//
//        private long countToken(java.io.InputStream input, String token) throws IOException {
//                byte[] needle = token.getBytes(java.nio.charset.StandardCharsets.UTF_8);
//                byte[] buffer = new byte[64 * 1024];
//                int matched = 0;
//                long count = 0;
//                try (input) {
//                        int read;
//                        while ((read = input.read(buffer)) >= 0)
//                                for (int i = 0; i < read; i++) {
//                                        if (buffer[i] == needle[matched]) {
//                                                if (++matched == needle.length) {
//                                                        count++;
//                                                        matched = 0;
//                                                }
//                                        } else
//                                                matched = buffer[i] == needle[0] ? 1 : 0;
//                                }
//                }
//                return count;
//        }
//
//        @Test
//        @WithMockUser(username = "ordinary-user", roles = "USER")
//        void userCannotReadOrTriggerEnrichmentApis() throws Exception {
//                UUID batchId = committedBatchWithoutEnrichment().getId();
//                mvc.perform(get("/api/reports/wiz_va/imports/" + batchId + "/enrichments"))
//                                .andExpect(status().isForbidden());
//                mvc.perform(multipart("/api/reports/wiz_va/imports/" + batchId + "/enrichments")
//                                .with(csrf()))
//                                .andExpect(status().isForbidden());
//                UUID runId = UUID.randomUUID();
//                mvc.perform(get("/api/admin/enrichments/" + runId)).andExpect(status().isForbidden());
//                mvc.perform(get("/api/admin/enrichments/" + runId + "/results")).andExpect(status().isForbidden());
//        }
//
//        @Test
//        @WithMockUser(username = ADMIN, roles = "ADMIN")
//        void doesNotLogReportCellContentsAndPropagatesCorrelationToErrorsAndAudit() throws Exception {
//                importCmdb("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email\nAlice,alice@example.test\n");
//                importCmdb("GCP",
//                                "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID\nweb01,10.11.0.1,web01.test,Portal,Prod,Alice,APP-1\n");
//                importCmdb("APP_INVENTORY", "ApplicationId\nAPP-1\n");
//                String secret = "SENSITIVE_REPORT_CELL_" + UUID.randomUUID();
//                Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
//                ListAppender<ILoggingEvent> appender = new ListAppender<>();
//                appender.start();
//                logger.addAppender(appender);
//                String correlation = "safe-log-" + UUID.randomUUID();
//                UUID batch;
//                try {
//                        batch = upload("WIZ",
//                                        "UID,Targets,Display Name,Risk Rating\nL-1,10.11.0.1," + secret + ",High\n",
//                                        correlation);
//                } finally {
//                        logger.detachAppender(appender);
//                }
//                assertTrue(appender.list.stream().noneMatch(event -> event.getFormattedMessage().contains(secret)));
//                EnrichmentRun run = runFor(batch);
//                assertEquals(correlation, run.getCorrelationId());
//                assertEquals("COMPLETED", run.getStatus());
//        }
//
//        private static String canonicalReport(String section) {
//                return switch (section) {
//                        case "gcp_va" -> "gcp_va";
//                        case "INTERNAL_VA_BRINQA" -> "internal_va";
//                        case "WIZ" -> "wiz_va";
//                        case "APPSEC_FINDINGS_PT" -> "appsec_findings_pt";
//                        default -> section;
//                };
//        }
//
//        private UUID importCmdb(String dataset, String csv) {
//                dataset = switch (dataset) {
//                        case "OWNER_EMAIL_MAPPING" -> "OWNER_EMAIL_MAPPING";
//                        case "SERVER" -> "SERVER";
//                        case "APP_INVENTORY" -> "APPLICATION_INVENTORY";
//                        default -> dataset;
//                };
//                csv = csv.replace("Host,", "Hostname,").replace("Associated's Email", "Email");
//                MockMultipartFile file = new MockMultipartFile("file", dataset.toLowerCase() + ".csv", "text/csv",
//                                csv.getBytes());
//                Map<String, Object> draft = cmdb.beginUpload(dataset, file, ADMIN);
//                @SuppressWarnings("unchecked")
//                List<Map<String, Object>> candidates = (List<Map<String, Object>>) draft.get("candidates");
//                Map<String, Object> candidate = candidates.getFirst();
//                @SuppressWarnings("unchecked")
//                Map<String, Integer> mapping = (Map<String, Integer>) candidate.get("suggestedMapping");
//                Map<String, Object> completed = cmdb.confirm(UUID.fromString(draft.get("id").toString()),
//                                ((Number) candidate.get("sheetIndex")).intValue(),
//                                ((Number) candidate.get("headerRow")).intValue(),
//                                mapping, ADMIN);
//                assertEquals("READY", completed.get("status"));
//                return UUID.fromString(completed.get("id").toString());
//        }
//
//        private UUID upload(String section, String csv, String correlation) throws Exception {
//                section = canonicalReport(section);
//                var response = mvc.perform(multipart("/api/reports/" + canonicalReport(section) + "/imports")
//                                .file(new MockMultipartFile("file", "report.csv", "text/csv", csv.getBytes()))
//                                .header("X-Correlation-ID", correlation).with(csrf())).andReturn();
//                String batchStatus = com.jayway.jsonpath.JsonPath.read(
//                                response.getResponse().getContentAsString(), "$.data.status");
//                if ("FAILED".equals(batchStatus)) {
//                        assertEquals(422, response.getResponse().getStatus(), "Failed imports must return HTTP 422");
//                        assertEquals(false, com.jayway.jsonpath.JsonPath.read(
//                                        response.getResponse().getContentAsString(), "$.success"));
//                } else if (!"RECONCILING".equals(batchStatus)) {
//                        assertEquals(201, response.getResponse().getStatus(),
//                                        "Only a committed import is a successful upload");
//                        assertEquals("COMMITTED", batchStatus,
//                                        "A successful upload response must contain the final status");
//                }
//                return UUID.fromString(com.jayway.jsonpath.JsonPath.read(response.getResponse().getContentAsString(),
//                                "$.data.id"));
//        }
//
//        private UUID uploadConcurrent(String section, String identity, String displayName, CountDownLatch ready,
//                        CountDownLatch start)
//                        throws Exception {
//                section = canonicalReport(section);
//                ready.countDown();
//                start.await();
//                var response = mvc.perform(multipart("/api/reports/" + canonicalReport(section) + "/imports")
//                                .file(new MockMultipartFile("file", "concurrent.csv", "text/csv",
//                                                ("UID,Targets,Display Name,Risk Rating\n" + identity + ",10.16.0.1,"
//                                                                + displayName + ",High\n").getBytes()))
//                                .header("X-Correlation-ID", "concurrent-" + UUID.randomUUID())
//                                .with(user(ADMIN).roles("ADMIN")).with(csrf()))
//                                .andExpect(status().isCreated()).andReturn();
//                return UUID.fromString(com.jayway.jsonpath.JsonPath.read(response.getResponse().getContentAsString(),
//                                "$.data.id"));
//        }
//
//        private EnrichmentRun runFor(UUID batchId) {
//                return runs.findByImportBatchIdOrderByStartedAtDesc(batchId,
//                                org.springframework.data.domain.PageRequest.of(0, 10)).getContent().getFirst();
//        }
//
//        private List<ReportRecordEnrichment> results(UUID runId) {
//                return enriched.findByEnrichmentRunIdOrderBySourceRowNumberAsc(runId,
//                                org.springframework.data.domain.PageRequest.of(0, 1000)).getContent();
//        }
//
//        private UUID startBackfill(UUID batchId, boolean rerun) throws Exception {
//                var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
//                                "/api/reports/wiz_va/imports/" + batchId + "/enrichments")
//                                .param("rerun", Boolean.toString(rerun)).with(csrf()))
//                                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.status").value("COMPLETED"))
//                                .andReturn();
//                return UUID.fromString(com.jayway.jsonpath.JsonPath.read(response.getResponse().getContentAsString(),
//                                "$.data.id"));
//        }
//
//        private ImportBatch committedBatchWithoutEnrichment() {
//                SourceFile source = sourceFiles.save(new SourceFile(UUID.randomUUID(), "old-report.csv",
//                                "historic/" + UUID.randomUUID() + ".dat", 10, "text/csv", ".csv", "a".repeat(64),
//                                ADMIN));
//                ImportBatch batch = batchService.createBatch(ReportType.wiz_va, source);
//                batchService.transitionTo(batch.getId(), ImportStatus.VALIDATING);
//                batchService.completeStage(batch.getId(), "VALIDATING", ImportStatus.STAGING, 1,
//                                "Validated old import");
//                sourceWriter.saveChunk(batch.getId(), List.of(new ReportRecordPersistenceService.SourceRow(2, "OLD-1",
//                                Map.of("UID", "OLD-1", "Targets", "10.6.0.1", "Display Name", "Historic"))));
//                batchService.updateImportCounts(batch.getId(), 1, 1, 0);
//                batchService.completeStage(batch.getId(), "STAGING", ImportStatus.ENRICHING, 1, "Staged old import");
//                batchService.recordStageExecution(batch.getId(), "ENRICHING", StageStatus.SKIPPED, 0, Instant.now(),
//                                Instant.now(), "Imported before enrichment");
//                batchService.transitionTo(batch.getId(), ImportStatus.RECONCILING);
//                batchService.recordStageExecution(batch.getId(), "RECONCILING", StageStatus.SKIPPED, 0, Instant.now(),
//                                Instant.now(), "Reconciliation not yet implemented");
//                return batchService.commitAndActivate(batch.getId());
//        }
//}
