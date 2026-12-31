package com.company.vapt.ingestion;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.repository.FindingReadRepository;
import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import com.company.vapt.report.controller.ReportSectionController;
import com.company.vapt.ingestion.controller.ImportController;
import com.company.vapt.report.domain.ReconciliationType;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.company.vapt.audit.domain.AuditEvent;
import com.company.vapt.audit.repository.AuditEventRepository;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.cmdb.service.CmdbManagementService;
import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.repository.SourceFileRepository;
import com.company.vapt.ingestion.entity.ReportImportRecord;
import com.company.vapt.ingestion.repository.ReportImportRecordRepository;
import com.company.vapt.ingestion.repository.ImportBatchStageRepository;
import com.company.vapt.ingestion.service.ReportRecordPersistenceService;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.user.domain.AppUser;
import com.company.vapt.user.repository.AppUserRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.UUID;
import java.util.List;
import java.io.ByteArrayOutputStream;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;

import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyList;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for ImportController and ReportSectionController.
 * Tests run against embedded PostgreSQL with the test profile.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ImportControllerIntegrationTest {

    private static final Path TEST_STORAGE_ROOT = createTestStorageRoot();

    private static Path createTestStorageRoot() {
        try {
            return Files.createTempDirectory("vapt-import-controller-test-");
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void configureTemporaryStorage(DynamicPropertyRegistry registry) {
        registry.add("vapt.storage.root-dir", () -> TEST_STORAGE_ROOT.toString());
    }

    @AfterAll
    static void removeTemporaryStorage() throws IOException {
        if (Files.exists(TEST_STORAGE_ROOT)) {
            try (var paths = Files.walk(TEST_STORAGE_ROOT)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException e) {
                        throw new RuntimeException("Failed to clean test storage path " + path, e);
                    }
                });
            }
        }
        org.junit.jupiter.api.Assertions.assertFalse(Files.exists(TEST_STORAGE_ROOT),
                "Temporary upload storage must be removed after the test class");
    }

    @AfterEach
    void cleanGeneratedUploadFiles() throws IOException {
        if (Files.exists(TEST_STORAGE_ROOT)) {
            try (var paths = Files.walk(TEST_STORAGE_ROOT)) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); }
                    catch (IOException e) { throw new RuntimeException("Failed to clean test upload", e); }
                });
            }
        }
    }

    @BeforeEach
    void ensureActiveCmdbVersionsForSuccessfulGeneralReportImports() {
        ensureDataset("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org4,Org5,Org6\nOrg5,cm5@example.test,,,\nOrg6,cm6@example.test,,,\n");
        ensureDataset("SERVER", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\nweb01,10.20.30.40,web01.example.test,TransUnion Portal,Production,Alice,APP-1,Web 01,Yes\n");
        ensureDataset("NETWORK", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\nnet01,10.20.30.41,net01.example.test,TransUnion Network,Production,Alice,APP-1,Net 01,Yes\n");
        ensureDataset("GCP", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\ngcp01,10.20.30.42,gcp01.example.test,TransUnion GCP,Production,Alice,APP-1,GCP 01,Yes\n");
        ensureDataset("APPLICATION_INVENTORY", "ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-1,Owner One,Owner Two\n");
    }

    private void ensureDataset(String key, String csv) {
        if (cmdbManagementService.active(key) != null) return;
        MockMultipartFile file = new MockMultipartFile("file", key.toLowerCase() + ".csv", "text/csv", csv.getBytes());
        var draft = cmdbManagementService.beginUpload(key, file, "admin@transunion.com");
        @SuppressWarnings("unchecked") List<java.util.Map<String, Object>> candidates = (List<java.util.Map<String, Object>>) draft.get("candidates");
        java.util.Map<String, Object> candidate = candidates.getFirst();
        @SuppressWarnings("unchecked") java.util.Map<String, Integer> mapping = (java.util.Map<String, Integer>) candidate.get("suggestedMapping");
        var completed = cmdbManagementService.confirm(UUID.fromString(draft.get("id").toString()),
                ((Number) candidate.get("sheetIndex")).intValue(), ((Number) candidate.get("headerRow")).intValue(),
                mapping, "admin@transunion.com");
        assertEquals("READY", completed.get("status"));
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired private com.company.vapt.ingestion.service.ImportJobWorker worker;
    @Autowired private com.company.vapt.finding.repository.ReportPublication publication;

    private ImportBatch batch(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        String id = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(),"$.data.id");
        return importBatchService.getBatch(UUID.fromString(id));
    }

    @Autowired private org.springframework.transaction.support.TransactionTemplate tx;
    private ImportBatch publishFixture(UUID id) {
        return tx.execute(status -> {
            publication.prepare(importBatchService.getBatch(id));
            return importBatchService.commitAndActivate(id);
        });
    }
    private void processQueued(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        assertEquals(ImportStatus.RECEIVED,batch(result).getStatus());
        worker.dispatchNext();
    }


    @MockitoSpyBean
    private SourceFileRepository sourceFileRepository;

    @MockitoSpyBean
    private ImportBatchRepository importBatchRepository;

    @Autowired
    private ReportImportRecordRepository reportImportRecordRepository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EnrichmentRunRepository enrichmentRunRepository;
    @Autowired private FindingReadRepository findingReadRepository;

    @Autowired
    private ImportBatchStageRepository importBatchStageRepository;

    @MockitoSpyBean
    private ReportRecordPersistenceService recordPersistenceService;

    @MockitoSpyBean
    private AuditEventRepository auditEventRepository;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private ImportBatchService importBatchService;

    @Autowired private CmdbManagementService cmdbManagementService;

    // ---------------------------------------------------------------------------
    // Helper: build a valid CSV multipart file
    // ---------------------------------------------------------------------------
    private MockMultipartFile csvFile(String paramName) {
        byte[] content = ("UID,Targets,Display Name,Risk Rating,Hostname,Severity,Due date (UTC)\n001,server1,Finding-"+UUID.randomUUID()+",High,server1,HIGH,2027-03-04 16:25:00\n002,server2,Finding-"+UUID.randomUUID()+",Medium,server2,MEDIUM,\n").getBytes();
        return new MockMultipartFile(paramName, "findings.csv", "text/csv", content);
    }

    // ---------------------------------------------------------------------------
    // Helper: build a fake SourceFile entity (bypasses real storage)
    // ---------------------------------------------------------------------------
    private SourceFile savedSourceFile(String section) {
        SourceFile sf = new SourceFile(
                UUID.randomUUID(),
                "findings.csv",
                section.toLowerCase() + "/" + UUID.randomUUID() + ".dat",
                512L,
                "text/csv",
                ".csv",
                UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""),
                "test-user@transunion.com"
        );
        return sourceFileRepository.save(sf);
    }

    // ---------------------------------------------------------------------------
    // Test 1: Unauthenticated access to section list → 403 (session-based auth;
    //         no AuthenticationEntryPoint returns 401 for anonymous JSON requests)
    // ---------------------------------------------------------------------------
    @Test
    void unauthenticatedUserCannotListSections() throws Exception {
        mockMvc.perform(get("/api/reports"))
                .andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------------------
    // Test 2: USER cannot list report sections while section-level grants are undefined.
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "user@transunion.com", roles = {"USER"})
    void userCannotListSectionsUntilSectionPermissionsAreDefined() throws Exception {
        mockMvc.perform(get("/api/reports"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "user@transunion.com", roles = {"USER"})
    void userCannotReadImportHistoryDetailsOrActivePointerWithoutSectionGrant() throws Exception {
        SourceFile source = savedSourceFile("gcp_va");
        ImportBatch batch = importBatchService.createBatch(ReportType.gcp_va, source);

        mockMvc.perform(get("/api/reports/gcp_va"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/reports/gcp_va/imports"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/reports/gcp_va/imports/active"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/reports/gcp_va/imports/" + batch.getId()))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------------------
    // Test 3: Admin can get a specific section by ID
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void adminCanGetSectionById() throws Exception {
        mockMvc.perform(get("/api/reports/gcp_va"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("gcp_va"))
                .andExpect(jsonPath("$.data.reconciliationType").value("UID_BASED"));
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void adminCanListAllSixSections() throws Exception {
        mockMvc.perform(get("/api/reports"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(6)));
    }

    // ---------------------------------------------------------------------------
    // Test 4: Invalid section ID → 404
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void invalidSectionIdReturns404() throws Exception {
        mockMvc.perform(get("/api/reports/NONEXISTENT_SECTION"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"));
    }

    // ---------------------------------------------------------------------------
    // Test 5: Non-admin cannot upload (403)
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "user@transunion.com", roles = {"USER"})
    void nonAdminCannotUploadFile() throws Exception {
        MockMultipartFile file = csvFile("file");
        mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(file)
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------------------
    // Test 6: Admin can upload a valid CSV file → 202 with batch DTO
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = {"ADMIN"})
    void adminCanUploadValidCsvFile() throws Exception {
        MockMultipartFile file = csvFile("file");
        String correlationId = "task6-upload-" + UUID.randomUUID();
        long uploadMetricBefore = metricCount("import.upload", "UPLOAD", "SUCCESS");
        long apiMetricBefore = metricCount("api.request", "HTTP", "SUCCESS");
        var result = mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(file)
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId)
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").isNotEmpty())
                .andExpect(jsonPath("$.data.reportSectionId").value("gcp_va"))
                .andExpect(r -> assertEquals("COMMITTED",batch(r).getStatus().name()))
                .andExpect(r -> assertEquals(true,batch(r).isActive()))
                .andExpect(r -> assertEquals(2,batch(r).getTotalRows()))
                .andExpect(r -> assertEquals(2,batch(r).getAcceptedRows()))
                .andExpect(jsonPath("$.data.originalFilename").value("findings.csv"))
                .andReturn();

        UUID batchId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.id"));
        AppUser admin = appUserRepository.findByEmail("manohar.kaloni@transunion.com").orElseThrow();
        List<AuditEvent> requestEvents = auditEventRepository.findAll().stream()
                .filter(event -> correlationId.equals(event.getCorrelationId()))
                .toList();
        assertTrue(requestEvents.size() >= 2);
        AuditEvent uploaded = requestEvents.stream().filter(e -> e.getAction().equals("SOURCE_FILE_UPLOADED")).findFirst().orElseThrow();
        AuditEvent created = requestEvents.stream().filter(e -> e.getAction().equals("IMPORT_BATCH_CREATED")).findFirst().orElseThrow();
        assertEquals(String.valueOf(admin.getId()), uploaded.getActorId());
        assertEquals("ADMIN", uploaded.getActorType());
        assertEquals("SOURCE_FILE", uploaded.getTargetType());
        assertTrue(uploaded.getDetails().contains("section=gcp_va"));
        assertTrue(uploaded.getDetails().contains("batchId=" + batchId));
        assertNotNull(uploaded.getTimestamp());
        assertEquals(String.valueOf(admin.getId()), created.getActorId());
        assertEquals("IMPORT_BATCH", created.getTargetType());
        assertEquals(batchId.toString(), created.getTargetId());
        assertEquals(correlationId, created.getCorrelationId());
        assertNotNull(created.getTimestamp());
        assertTrue(auditEventRepository.findAll().stream().anyMatch(e -> e.getAction().equals("REPORT_ENRICHMENT_STARTED")));
        assertTrue(auditEventRepository.findAll().stream().anyMatch(e -> e.getAction().equals("REPORT_ENRICHMENT_COMPLETED")));
        assertTrue(auditEventRepository.findAll().stream().anyMatch(e -> e.getAction().equals("FINDING_RECONCILIATION_COMPLETED")));
        assertEquals(uploadMetricBefore + 1, metricCount("import.upload", "UPLOAD", "SUCCESS"));
        assertEquals(apiMetricBefore + 1, metricCount("api.request", "HTTP", "SUCCESS"));
        assertEquals(0, reportImportRecordRepository.countByImportBatchId(batchId));
        assertEquals(java.time.Instant.parse("2027-03-04T16:25:00Z"),jdbc.queryForObject(
                "select sla_due_at from gcp_va_finding where uid='001'",java.sql.Timestamp.class).toInstant());
        assertNull(jdbc.queryForObject("select sla_due_at from gcp_va_finding where uid='002'",java.sql.Timestamp.class));
        assertEquals(2, jdbc.queryForObject("select count(*) from gcp_va_finding where uid in ('001','002')", Integer.class));
        assertTrue(importBatchStageRepository.findByBatchIdOrderByIdAsc(batchId).stream()
                .anyMatch(stage -> "ENRICHING".equals(stage.getStage()) && stage.getStatus().name().equals("COMPLETED")));
        assertTrue(importBatchStageRepository.findByBatchIdOrderByIdAsc(batchId).stream()
                .anyMatch(stage -> "RECONCILING".equals(stage.getStage()) && stage.getStatus().name().equals("COMPLETED")));
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void partialUploadWaitsForCompleteFileAndFinalBatchMergesRows() throws Exception {
        LocalDate reportDate = LocalDate.now().minusDays(1);
        UUID activeBefore = importBatchRepository.findByReportTypeAndActiveTrue("gcp_va").map(ImportBatch::getId).orElse(null);
        MockMultipartFile partial = new MockMultipartFile("file", "partial-one.csv", "text/csv",
                "UID,Targets,Display Name,Risk Rating,Hostname,Severity\nMP-001,server1,Partial finding,High,server1,HIGH\n".getBytes());
        var partialResult = mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(partial).param("reportDate", reportDate.toString()).param("completeSnapshot", "false").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("STAGED_PARTIAL",batch(r).getStatus().name()))
                .andExpect(r -> assertEquals(false,batch(r).isCompleteSnapshot()))
                .andReturn();
        UUID partialId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                partialResult.getResponse().getContentAsString(), "$.data.id"));
        assertEquals(1, reportImportRecordRepository.countByImportBatchId(partialId));
        assertEquals(activeBefore, importBatchRepository.findByReportTypeAndActiveTrue("gcp_va").map(ImportBatch::getId).orElse(null));

        MockMultipartFile partialTwo = new MockMultipartFile("file", "partial-two.csv", "text/csv",
                "UID,Targets,Display Name,Risk Rating,Hostname,Severity\nMP-002,server2,Second partial finding,Medium,server2,MEDIUM\n".getBytes());
        var partialTwoResult = mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(partialTwo).param("reportDate", reportDate.toString()).param("completeSnapshot", "false").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("STAGED_PARTIAL",batch(r).getStatus().name()))
                .andReturn();
        UUID partialTwoId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                partialTwoResult.getResponse().getContentAsString(), "$.data.id"));

        MockMultipartFile complete = new MockMultipartFile("file", "complete.csv", "text/csv",
                "UID,Targets,Display Name,Risk Rating,Hostname,Severity\nMP-002,server2,Complete version supersedes partial,Medium,server2,MEDIUM\nMP-003,server3,Complete finding,Critical,server3,CRITICAL\n".getBytes());
        var completeResult = mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(complete).param("reportDate", reportDate.toString()).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("COMMITTED",batch(r).getStatus().name()))
                .andExpect(r -> assertEquals(3,batch(r).getAcceptedRows()))
                .andExpect(r -> assertEquals(true,batch(r).getDiagnostics().contains("multiPart")))
                .andReturn();
        UUID completeId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                completeResult.getResponse().getContentAsString(), "$.data.id"));
        assertEquals(ImportStatus.MERGED, importBatchRepository.findById(partialId).orElseThrow().getStatus());
        assertEquals(ImportStatus.MERGED, importBatchRepository.findById(partialTwoId).orElseThrow().getStatus());
        assertTrue(reportImportRecordRepository.findByImportBatchIdOrderBySourceRowNumber(completeId).isEmpty());
        assertTrue(enrichmentRunRepository.findFirstByImportBatchIdAndStatusOrderByStartedAtDesc(completeId, "COMPLETED").isPresent());
        assertEquals(3, jdbc.queryForObject("select count(*) from gcp_va_finding where uid in ('MP-001','MP-002','MP-003')", Integer.class));
        assertEquals("Complete version supersedes partial", jdbc.queryForObject(
                "select display_name from gcp_va_finding where uid='MP-002'", String.class));
        long dashboardOpenCount = findingReadRepository.aggregateLifecycle("gcp_va", true, null,
                        null, null, null, null, null, null, null).stream()
                .filter(row -> "OPEN".equals(row[0])).mapToLong(row -> (Long) row[1]).sum();
        assertEquals(3L, dashboardOpenCount);

        MockMultipartFile latePartial = new MockMultipartFile("file", "late-partial.csv", "text/csv",
                "UID,Targets,Display Name,Risk Rating,Hostname,Severity\nMP-004,server4,Late partial,Low,server4,LOW\n".getBytes());
        mockMvc.perform(multipart("/api/reports/gcp_va/imports").file(latePartial)
                        .param("reportDate", reportDate.toString()).param("completeSnapshot", "false").with(csrf()))
                .andExpect(status().isBadRequest());

        MockMultipartFile nextDatePartial = new MockMultipartFile("file", "next-date-partial.csv", "text/csv",
                "UID,Targets,Display Name,Risk Rating,Hostname,Severity\nMP-005,server5,Next date partial,Low,server5,LOW\n".getBytes());
        mockMvc.perform(multipart("/api/reports/gcp_va/imports").file(nextDatePartial)
                        .param("reportDate", LocalDate.now().toString()).param("completeSnapshot", "false").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("STAGED_PARTIAL",batch(r).getStatus().name()));
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void sourceFileMetadataPersistenceFailureDeletesStoredFileAndLeavesNoRows() throws Exception {
        long sourceCountBefore = sourceFileRepository.count();
        long batchCountBefore = importBatchRepository.count();
        long storedFilesBefore = countStoredFiles();
        doThrow(new IllegalStateException("forced source metadata failure"))
                .when(sourceFileRepository).save(any(SourceFile.class));

        mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(csvFile("file"))
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isInternalServerError());

        org.junit.jupiter.api.Assertions.assertEquals(sourceCountBefore, sourceFileRepository.count());
        org.junit.jupiter.api.Assertions.assertEquals(batchCountBefore, importBatchRepository.count());
        org.junit.jupiter.api.Assertions.assertEquals(storedFilesBefore, countStoredFiles());
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void auditPersistenceFailureIsVisibleAndRollsBackUpload() throws Exception {
        long sourceCountBefore = sourceFileRepository.count();
        long batchCountBefore = importBatchRepository.count();
        long auditCountBefore = auditEventRepository.count();
        long storedFilesBefore = countStoredFiles();
        long uploadFailureBefore = metricCount("import.upload", "UPLOAD", "FAILURE");
        long apiFailureBefore = metricCount("api.request", "HTTP", "SERVER_ERROR");
        String correlationId = "task6-audit-failure-" + UUID.randomUUID();
        doAnswer(invocation -> {
            AuditEvent event = invocation.getArgument(0);
            if ("SOURCE_FILE_UPLOADED".equals(event.getAction())) {
                throw new IllegalStateException("forced second audit persistence failure");
            }
            return invocation.callRealMethod();
        }).when(auditEventRepository).save(any(AuditEvent.class));

        mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(csvFile("file"))
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId)
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, correlationId));

        assertEquals(sourceCountBefore, sourceFileRepository.count());
        assertEquals(batchCountBefore, importBatchRepository.count());
        assertEquals(auditCountBefore, auditEventRepository.count());
        assertEquals(storedFilesBefore, countStoredFiles());
        assertEquals(uploadFailureBefore + 1, metricCount("import.upload", "UPLOAD", "FAILURE"));
        assertEquals(apiFailureBefore + 1, metricCount("api.request", "HTTP", "SERVER_ERROR"));
        assertFalse(auditEventRepository.findAll().stream().anyMatch(e -> correlationId.equals(e.getCorrelationId())));
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void uploadedReportContentsAreNotWrittenToApplicationLogs() throws Exception {
        String secretCell = "SENSITIVE_REPORT_CELL_" + UUID.randomUUID();
        MockMultipartFile file = new MockMultipartFile("file", "private-findings.csv", "text/csv",
                ("UID,Targets,Display Name,Risk Rating\n" + secretCell + ",10.20.30.40,Secret fixture,High\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Logger applicationLogger = (Logger) LoggerFactory.getLogger("com.company.vapt");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        applicationLogger.addAppender(appender);
        try {
            mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                            .file(file)
                            .param("completeSnapshot", "true").with(csrf()))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued);
            assertTrue(appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .noneMatch(message -> message.contains(secretCell)));
        } finally {
            applicationLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void warnsWhenRequestedReportDateIsMoreThanThirtyDaysBehindLatest() throws Exception {
        createCommittedHistoryBatch(ReportType.wiz_va, savedSourceFile("wiz_va"), LocalDate.now());
        Logger applicationLogger = (Logger) LoggerFactory.getLogger("com.company.vapt");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        applicationLogger.addAppender(appender);
        try {
            mockMvc.perform(multipart("/api/reports/wiz_va/imports")
                            .file(csvFile("file"))
                            .param("reportDate", LocalDate.now().minusDays(60).toString())
                            .param("completeSnapshot", "true").with(csrf()))
                    .andExpect(status().isBadRequest());
            assertTrue(appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                    .anyMatch(message -> message.contains("operation=import.validation event=old_report_date")
                            && message.contains("daysBehind=60")));
        } finally {
            applicationLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void batchPersistenceFailureRollsBackSourceMetadataAndDeletesStoredFile() throws Exception {
        long sourceCountBefore = sourceFileRepository.count();
        long batchCountBefore = importBatchRepository.count();
        long storedFilesBefore = countStoredFiles();
        doThrow(new IllegalStateException("forced batch persistence failure"))
                .when(importBatchRepository).save(any(ImportBatch.class));

        mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(csvFile("file"))
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isInternalServerError());

        org.junit.jupiter.api.Assertions.assertEquals(sourceCountBefore, sourceFileRepository.count());
        org.junit.jupiter.api.Assertions.assertEquals(batchCountBefore, importBatchRepository.count());
        org.junit.jupiter.api.Assertions.assertEquals(storedFilesBefore, countStoredFiles());
    }

    private long countStoredFiles() throws IOException {
        if (!Files.exists(TEST_STORAGE_ROOT)) {
            return 0;
        }
        try (var paths = Files.walk(TEST_STORAGE_ROOT)) {
            return paths.filter(Files::isRegularFile).count();
        }
    }

    private long metricCount(String name, String stage, String result) {
        Timer timer = meterRegistry.find(name).tag("stage", stage).tag("result", result).timer();
        return timer != null ? timer.count() : 0;
    }

    // ---------------------------------------------------------------------------
    // Test 7: Upload to invalid section → 404
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void uploadToInvalidSectionReturns404() throws Exception {
        MockMultipartFile file = csvFile("file");
        mockMvc.perform(multipart("/api/reports/FAKE_SECTION/imports")
                        .file(file)
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------------------
    // Test 8: Upload empty file → 400
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void uploadEmptyFileReturns400() throws Exception {
        MockMultipartFile emptyFile = new MockMultipartFile("file", "empty.csv", "text/csv", new byte[0]);
        mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(emptyFile)
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------------------
    // Test 9: Upload unsupported file type (e.g. .txt renamed) → 400
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void uploadUnsupportedExtensionReturns400() throws Exception {
        byte[] content = "some text".getBytes();
        MockMultipartFile badFile = new MockMultipartFile("file", "malware.exe", "application/octet-stream", content);
        mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(badFile)
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = {"ADMIN"})
    void importsRealXlsAndXlsxWorkbooksWithHeaderRowsAndBlankCells() throws Exception {
        int dateOffset = 0;
        for (String extension : List.of("xls", "xlsx")) {
            MockMultipartFile file = workbookFile("file", extension);
            var result = mockMvc.perform(multipart("/api/reports/wiz_va/imports")
                            .file(file)
                            .param("reportDate", LocalDate.now().minusDays(30L - dateOffset++).toString())
                            .param("completeSnapshot", "true").with(csrf()))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                    .andExpect(r -> assertEquals("COMMITTED",batch(r).getStatus().name()))
                    .andExpect(r -> assertEquals(2,batch(r).getAcceptedRows()))
                    .andReturn();
            UUID batchId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                    result.getResponse().getContentAsString(), "$.data.id"));
            var dataPage = mockMvc.perform(get("/api/reports/wiz_va/data"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(2))
                    .andReturn().getResponse().getContentAsString();
            assertTrue(dataPage.contains("WIZ-001"));
            assertTrue(dataPage.contains("000042"));
            assertTrue(dataPage.contains("Weak TLS Cipher"));
        }
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void missingIdentityHeaderFailsWithoutActivatingOrLeavingRows() throws Exception {
        MockMultipartFile invalid = new MockMultipartFile("file", "invalid.csv", "text/csv",
                "hostname,severity\nserver1,HIGH\n".getBytes());
        mockMvc.perform(multipart("/api/reports/internal_va/imports")
                        .file(invalid).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(r -> assertEquals("FAILED",batch(r).getStatus().name()))
                .andExpect(r -> assertEquals(false,batch(r).isActive()))
                .andExpect(r -> assertTrue(batch(r).getErrorDetails().contains("IDENTITY_HEADER_MISSING")))
                .andExpect(r -> org.hamcrest.MatcherAssert.assertThat(batch(r).getErrorMessage(),containsString("UID column is required")));
        assertTrue(importBatchRepository.findByReportTypeAndActiveTrue("internal_va").isEmpty());
        assertEquals(0, reportImportRecordRepository.count());
    }

    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = {"ADMIN"})
    void appSecUsesRecordIdAsIdentity() throws Exception {
        MockMultipartFile wrongIdentity = new MockMultipartFile("file", "appsec.csv", "text/csv",
                "Title,Severity\nFinding,HIGH\n".getBytes());
        var failed = mockMvc.perform(multipart("/api/reports/appsec_findings_pt/imports")
                        .file(wrongIdentity).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(r -> assertEquals("FAILED",batch(r).getStatus().name()))
                .andReturn();
        UUID failedBatchId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                failed.getResponse().getContentAsString(), "$.data.id"));
        mockMvc.perform(get("/api/reports/appsec_findings_pt/imports/" + failedBatchId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.errorDetails").value(containsString("IDENTITY_HEADER_MISSING")));

        MockMultipartFile correctIdentity = new MockMultipartFile("file", "appsec.csv", "text/csv",
                "Record Id,Primary Owner,Title,Severity\nREC-1,Alice,Finding,HIGH\n".getBytes());
        var result = mockMvc.perform(multipart("/api/reports/appsec_findings_pt/imports")
                        .file(correctIdentity).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("COMMITTED",batch(r).getStatus().name()))
                .andReturn();
        UUID batchId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(), "$.data.id"));
        assertEquals(0, reportImportRecordRepository.countByImportBatchId(batchId));
        assertEquals("REC-1", jdbc.queryForObject("select record_id from appsec_findings_pt_finding where record_id='REC-1'", String.class));
        assertEquals("Alice",jdbc.queryForObject("select owned_by from appsec_findings_pt_finding where record_id='REC-1'",String.class));
        assertEquals("alice@example.test/cm5@example.test/cm6@example.test",jdbc.queryForObject(
                "select owner_email||'/'||cm5||'/'||cm6 from appsec_findings_pt_finding where record_id='REC-1'",String.class));
        UUID id = jdbc.queryForObject("select id from appsec_findings_pt_finding where record_id='REC-1'", UUID.class);
        String action = """
                {"action":"REMEDIATION_DATE","selectedDate":"%s","comment":"Fix scheduled","commentKey":"%s"}
                """.formatted(LocalDate.now().plusDays(10), UUID.randomUUID());
        mockMvc.perform(post("/api/findings/" + id + "/remediation").with(csrf())
                .contentType("application/json").content(action)).andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject("select count(*) from appsec_findings_pt_comment where finding_id=? and comment_text='Fix scheduled'",Integer.class,id));
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void duplicateIdentityRowsAreCommittedForIdentityResolution() throws Exception {
        MockMultipartFile duplicate = new MockMultipartFile("file", "duplicates.csv", "text/csv",
                "UID,Targets,Display Name,Risk Rating,Severity\nDUP-1,server1,Duplicate one,High,HIGH\nDUP-1,server2,Duplicate two,Low,LOW\n".getBytes());
        mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(duplicate).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("REVIEW_REQUIRED",batch(r).getStatus().name()))
                .andExpect(r -> assertEquals(false,batch(r).isActive()))
                .andExpect(r -> assertEquals(2,batch(r).getTotalRows()))
                .andExpect(r -> assertEquals(2,batch(r).getAcceptedRows()));
        UUID batchId = importBatchRepository.findInProgressBatch("gcp_va").orElseThrow().getId();
        importBatchService.approveSnapshotReview(batchId,"admin@transunion.com","Inspect ambiguous source rows");
        worker.dispatchNext();
        String diagnostics = importBatchRepository.findById(batchId).orElseThrow().getDiagnostics();
        assertTrue(diagnostics.contains("DUPLICATE_UID"));
        assertTrue(reportImportRecordRepository.findByImportBatchIdOrderBySourceRowNumber(batchId).isEmpty());
        assertEquals(0, jdbc.queryForObject("select count(*) from gcp_va_finding where uid='DUP-1'",Integer.class));
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void largeCsvStagesInBoundedChunksThenRemovesTransientRowsAfterCommit() throws Exception {
        StringBuilder csv = new StringBuilder("UID,Targets,Display Name,Risk Rating,Severity\n");
        for (int i = 0; i < 600; i++) csv.append("LARGE-").append(i).append(",server").append(i).append(",Finding ").append(i).append(",High,High\n");
        MockMultipartFile file = new MockMultipartFile("file", "large.csv", "text/csv", csv.toString().getBytes());
        var result = mockMvc.perform(multipart("/api/reports/wiz-va/imports").file(file).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("COMMITTED",batch(r).getStatus().name()))
                .andExpect(r -> assertEquals(600,batch(r).getTotalRows()))
                .andExpect(r -> assertEquals(600,batch(r).getAcceptedRows()))
                .andReturn();
        UUID batchId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.data.id"));
        assertEquals(0, reportImportRecordRepository.countByImportBatchId(batchId));
        ArgumentCaptor<List> chunks = ArgumentCaptor.forClass(List.class);
        verify(recordPersistenceService, times(1)).saveChunk(eq(batchId), chunks.capture());
        assertEquals(600, chunks.getAllValues().stream().mapToInt(List::size).sum());
        assertTrue(chunks.getAllValues().stream().allMatch(chunk -> chunk.size() <= 1000));
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void blankGeneralUidIsRetainedForIdentityResolution() throws Exception {
        MockMultipartFile invalidRow = new MockMultipartFile("file", "invalid-row.csv", "text/csv",
                "UID,Targets,Display Name,Risk Rating,Severity\n,server1,Missing identity,High,HIGH\n".getBytes());
        mockMvc.perform(multipart("/api/reports/gcp_va/imports").file(invalidRow).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("REVIEW_REQUIRED",batch(r).getStatus().name()))
                .andExpect(r -> assertEquals(1,batch(r).getTotalRows()))
                .andExpect(r -> assertEquals(1,batch(r).getAcceptedRows()));
        UUID batchId = importBatchRepository.findInProgressBatch("gcp_va").orElseThrow().getId();
        importBatchService.approveSnapshotReview(batchId,"admin@transunion.com","Inspect ambiguous source rows");
        worker.dispatchNext();
        String diagnostics = importBatchRepository.findById(batchId).orElseThrow().getDiagnostics();
        assertTrue(diagnostics.contains("MISSING_UID"));
        assertTrue(reportImportRecordRepository.findByImportBatchIdOrderBySourceRowNumber(batchId).isEmpty());
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void failedReplacementLeavesPreviousActiveImportIntact() throws Exception {
        LocalDate previousReportDate = LocalDate.now().minusDays(1);
        LocalDate currentReportDate = LocalDate.now();
        var successful = mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(csvFile("file")).param("reportDate", previousReportDate.toString()).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(r -> assertEquals("COMMITTED",batch(r).getStatus().name()))
                .andReturn();
        UUID activeBatchId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                successful.getResponse().getContentAsString(), "$.data.id"));

        MockMultipartFile invalid = new MockMultipartFile("file", "invalid.csv", "text/csv",
                "UID,Severity\nVALID,HIGH,UNMAPPED\n".getBytes());
        var failed = mockMvc.perform(multipart("/api/reports/gcp_va/imports")
                        .file(invalid).param("reportDate", currentReportDate.toString()).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED")).andDo(this::processQueued)
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(r -> assertEquals("FAILED",batch(r).getStatus().name()))
                .andReturn();
        UUID failedBatchId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(
                failed.getResponse().getContentAsString(), "$.data.id"));

        assertEquals(activeBatchId, importBatchRepository.findByReportTypeAndActiveTrue("gcp_va").orElseThrow().getId());
        assertEquals(0, reportImportRecordRepository.countByImportBatchId(activeBatchId));
        assertEquals(0, reportImportRecordRepository.countByImportBatchId(failedBatchId));
    }

    private MockMultipartFile workbookFile(String parameter, String extension) throws IOException {
        try (Workbook workbook = extension.equals("xlsx") ? new XSSFWorkbook() : new HSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Weekly Findings");
            var heading = sheet.createRow(2);
            heading.createCell(0).setCellValue("UID");
            heading.createCell(1).setCellValue("Risk Rating");
            heading.createCell(2).setCellValue("Display Name");
            heading.createCell(3).setCellValue("Targets");
            var first = sheet.createRow(3);
            first.createCell(0).setCellValue("WIZ-001");
            first.createCell(1).setCellValue("High");
            first.createCell(2).setCellValue("Weak TLS Cipher");
            first.createCell(3).setCellValue("10.20.30.40");
            var second = sheet.createRow(4);
            var numericId = second.createCell(0);
            numericId.setCellValue(42);
            var idStyle = workbook.createCellStyle();
            idStyle.setDataFormat(workbook.createDataFormat().getFormat("000000"));
            numericId.setCellStyle(idStyle);
            second.createCell(1).setCellValue("Medium");
            second.createCell(3).setCellValue("10.20.30.41");
            workbook.write(output);
            return new MockMultipartFile(parameter, "findings." + extension,
                    extension.equals("xlsx") ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "application/vnd.ms-excel",
                    output.toByteArray());
        }
    }

    // Test 10: Import history is paginated and scoped to a section
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void importHistoryIsReturnedPaginated() throws Exception {
        // Seed committed reports with distinct report dates for gcp_va.
        SourceFile sf1 = savedSourceFile("gcp_va");
        SourceFile sf2 = savedSourceFile("gcp_va");
        SourceFile sf3 = savedSourceFile("gcp_va");
        LocalDate firstDate = LocalDate.now().minusDays(2);
        createCommittedHistoryBatch(ReportType.gcp_va, sf1, firstDate);
        createCommittedHistoryBatch(ReportType.gcp_va, sf2, firstDate.plusDays(1));
        createCommittedHistoryBatch(ReportType.gcp_va, sf3, firstDate.plusDays(2));

        mockMvc.perform(get("/api/reports/gcp_va/imports")
                        .param("page", "0")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content").isArray())
                .andExpect(jsonPath("$.data.content", hasSize(2)))
                .andExpect(jsonPath("$.data.pageNumber").value(0))
                .andExpect(jsonPath("$.data.pageSize").value(2))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.last").value(false));

        mockMvc.perform(get("/api/reports/gcp_va/imports")
                        .param("page", "1")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content", hasSize(1)))
                .andExpect(jsonPath("$.data.pageNumber").value(1))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.last").value(true));
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void importBatchReadEndpointsLoadDtoMetadataOutsideRequestTransaction() throws Exception {
        SourceFile source = savedSourceFile("gcp_va");
        ImportBatch batch = importBatchService.createBatch(ReportType.gcp_va, source);
        UUID batchId = batch.getId();
        try {
            importBatchService.transitionTo(batchId, ImportStatus.VALIDATING);
            importBatchService.transitionTo(batchId, ImportStatus.STAGING);
            importBatchService.transitionTo(batchId, ImportStatus.ENRICHING);
            importBatchService.transitionTo(batchId, ImportStatus.RECONCILING);
            publishFixture(batchId);

            mockMvc.perform(get("/api/reports/gcp_va/imports")
                            .param("status", "COMMITTED"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.content[?(@.id == '" + batchId + "')].originalFilename")
                            .value(hasItem("findings.csv")));

            mockMvc.perform(get("/api/reports/gcp_va/imports/active"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.id").value(batchId.toString()))
                    .andExpect(jsonPath("$.data.originalFilename").value("findings.csv"));

            mockMvc.perform(get("/api/reports/gcp_va/imports/" + batchId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.originalFilename").value("findings.csv"));
        } finally {
            importBatchStageRepository.deleteAll(importBatchStageRepository.findByBatchIdOrderByIdAsc(batchId));
            auditEventRepository.deleteAll(auditEventRepository.findAll().stream()
                    .filter(event -> batchId.toString().equals(event.getTargetId())
                            || source.getId().toString().equals(event.getTargetId()))
                    .toList());
            importBatchRepository.deleteById(batchId);
            sourceFileRepository.deleteById(source.getId());
        }
    }

    // ---------------------------------------------------------------------------
    // Test 11: Cross-section isolation — GCP and Brinqa batches are independent
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void batchHistoryIsSectionIsolated() throws Exception {
        SourceFile gcpFile = savedSourceFile("gcp_va");
        SourceFile brinqaFile = savedSourceFile("internal_va");
        importBatchService.createBatch(ReportType.gcp_va, gcpFile);
        importBatchService.createBatch(ReportType.internal_va, brinqaFile);

        // GCP section should only return its own batch
        mockMvc.perform(get("/api/reports/gcp_va/imports"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].reportSectionId").value("gcp_va"));

        // Brinqa section should only return its own batch
        mockMvc.perform(get("/api/reports/internal_va/imports"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content[0].reportSectionId").value("internal_va"));
    }

    // ---------------------------------------------------------------------------
    // Test 12: Get batch detail by ID
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void getBatchDetailReturnsFullDetail() throws Exception {
        SourceFile sf = savedSourceFile("verizon_gcp_pt");
        ImportBatch batch = importBatchService.createBatch(ReportType.verizon_gcp_pt, sf);

        mockMvc.perform(get("/api/reports/verizon_gcp_pt/imports/" + batch.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value(batch.getId().toString()))
                .andExpect(jsonPath("$.data.reportSectionId").value("verizon_gcp_pt"))
                .andExpect(jsonPath("$.data.status").value("RECEIVED"))
                .andExpect(jsonPath("$.data.stages").isArray())
                // sha256Checksum included in detail
                .andExpect(jsonPath("$.data.sha256Checksum").isNotEmpty())
                // Physical storage path must NOT be exposed
                .andExpect(jsonPath("$.data.storagePath").doesNotExist());
    }

    // ---------------------------------------------------------------------------
    // Test 13: IDOR protection — batch from different section → 404
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void batchFromDifferentSectionReturns404() throws Exception {
        SourceFile sf = savedSourceFile("gcp_va");
        ImportBatch batch = importBatchService.createBatch(ReportType.gcp_va, sf);

        // Request the GCP batch under internal_va section → should be 404
        mockMvc.perform(get("/api/reports/internal_va/imports/" + batch.getId()))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------------------
    // Test 14: Get active batch when none exists → data is null, 200
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void getActiveBatchWhenNoneExistsReturnsNullData() throws Exception {
        mockMvc.perform(get("/api/reports/gcp_va/imports/active"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void getActiveBatchReturnsCommittedBatch() throws Exception {
        SourceFile source = savedSourceFile("wiz_va");
        ImportBatch batch = importBatchService.createBatch(ReportType.wiz_va, source);
        importBatchService.transitionTo(batch.getId(), ImportStatus.VALIDATING);
        importBatchService.transitionTo(batch.getId(), ImportStatus.STAGING);
        importBatchService.transitionTo(batch.getId(), ImportStatus.ENRICHING);
        importBatchService.transitionTo(batch.getId(), ImportStatus.RECONCILING);
        publishFixture(batch.getId());

        mockMvc.perform(get("/api/reports/wiz_va/imports/active"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(batch.getId().toString()))
                .andExpect(jsonPath("$.data.status").value("COMMITTED"))
                .andExpect(jsonPath("$.data.active").value(true));
    }

    // ---------------------------------------------------------------------------
    // Test 15: Status filter on import history
    // Verifies that the status filter only returns batches of the requested status.
    // Uses an exact fixture count; test transactions roll back between methods.
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void importHistoryFiltersByStatus() throws Exception {
        SourceFile sf = savedSourceFile("verizon_network_pt");
        ImportBatch validating = importBatchService.createBatch(ReportType.verizon_network_pt, sf);
        importBatchService.transitionTo(validating.getId(), ImportStatus.VALIDATING);

        // A single upload advances status; in-progress protection prevents two simultaneous batches.
        mockMvc.perform(get("/api/reports/verizon_network_pt/imports")
                        .param("status", "RECEIVED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(0))
                .andExpect(jsonPath("$.data.content", hasSize(0)));

        // Exact counts make unexpected fixture leakage visible.
        mockMvc.perform(get("/api/reports/verizon_network_pt/imports")
                        .param("status", "VALIDATING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.content", hasSize(1)))
                .andExpect(jsonPath("$.data.content[0].status").value("VALIDATING"));
    }

    private ImportBatch createCommittedHistoryBatch(ReportType type, SourceFile source, LocalDate reportDate) {
        ImportBatch batch = importBatchService.createBatch(type, source, reportDate);
        importBatchService.transitionTo(batch.getId(), ImportStatus.VALIDATING);
        importBatchService.transitionTo(batch.getId(), ImportStatus.STAGING);
        importBatchService.transitionTo(batch.getId(), ImportStatus.ENRICHING);
        importBatchService.transitionTo(batch.getId(), ImportStatus.RECONCILING);
        return publishFixture(batch.getId());
    }

    // ---------------------------------------------------------------------------
    // Test 16: Invalid status filter → 400
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void importHistoryWithInvalidStatusReturns400() throws Exception {
        mockMvc.perform(get("/api/reports/wiz_va/imports")
                        .param("status", "BOGUS_STATUS"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void liveProgressEndpointsExposeCurrentBatchStageAndRows() throws Exception {
        ImportBatch batch = importBatchService.createBatch(ReportType.wiz_va,
                savedSourceFile("wiz_va"), LocalDate.now());
        importBatchService.transitionTo(batch.getId(), ImportStatus.VALIDATING);
        importBatchService.updateImportCounts(batch.getId(), 250, 250, 0);

        mockMvc.perform(get("/api/reports/wiz_va/imports/progress"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.batchId").value(batch.getId().toString()))
                .andExpect(jsonPath("$.data.status").value("VALIDATING"))
                .andExpect(jsonPath("$.data.currentStage").value("VALIDATING"))
                .andExpect(jsonPath("$.data.processing").value(true))
                .andExpect(jsonPath("$.data.rowsProcessed").value(250))
                .andExpect(jsonPath("$.data.rowsTotal").value(250));

        mockMvc.perform(get("/api/reports/wiz_va/imports/{batchId}/progress", batch.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.batchId").value(batch.getId().toString()))
                .andExpect(jsonPath("$.data.processing").value(true));
    }

    // ---------------------------------------------------------------------------
    // Test 17: Response must not expose physical storage path
    // ---------------------------------------------------------------------------
    @Test
    @WithMockUser(username = "admin@transunion.com", roles = {"ADMIN"})
    void importHistoryResponseDoesNotExposeStoragePath() throws Exception {
        SourceFile sf = savedSourceFile("verizon_gcp_pt");
        importBatchService.createBatch(ReportType.verizon_gcp_pt, sf);

        mockMvc.perform(get("/api/reports/verizon_gcp_pt/imports"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].storagePath").doesNotExist())
                .andExpect(jsonPath("$.data.content[0].originalFilename").value("findings.csv"));
    }
    @Autowired private com.company.vapt.finding.service.ReportExportService exports;

    private static final String GCP_IMPORTS = "/api/reports/gcp-va/imports";

    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
    void finalizeWithoutReuploadThenReviewAndUndoReplacement() throws Exception {
        var first = mockMvc.perform(multipart(GCP_IMPORTS).file(csvFile("file"))
                        .param("reportDate", LocalDate.now().minusDays(1).toString())
                        .param("completeSnapshot", "false").with(csrf()))
                .andExpect(status().isAccepted()).andDo(this::processQueued).andReturn();
        assertEquals(ImportStatus.STAGED_PARTIAL, batch(first).getStatus());
        mockMvc.perform(post(GCP_IMPORTS + "/" + batch(first).getId() + "/finalize").with(csrf()))
                .andExpect(status().isOk());
        worker.dispatchNext();
        assertTrue(batch(first).isActive());

        var replacement = new MockMultipartFile("file", "new.csv", "text/csv",
                new String(csvFile("file").getBytes()).replace("001,", "003,").replace("002,", "004,").getBytes());
        var second = mockMvc.perform(multipart(GCP_IMPORTS).file(replacement).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andDo(this::processQueued).andReturn();
        assertEquals(ImportStatus.REVIEW_REQUIRED, batch(second).getStatus());
        assertTrue(batch(first).isActive());
        String path = GCP_IMPORTS + "/" + batch(second).getId();
        String reason = "{\"reason\":\"Checked the replacement report\"}";
        mockMvc.perform(post(path + "/snapshot-review/approve").with(csrf()).contentType("application/json").content(reason))
                .andExpect(status().isAccepted());
        worker.dispatchNext();
        assertTrue(batch(second).isActive());
        assertEquals(2, jdbc.queryForObject("select count(*) from gcp_va_finding where lifecycle_state='OPEN' and uid in ('003','004')", Integer.class));
        mockMvc.perform(post(path + "/rollback").with(csrf()).contentType("application/json").content(reason))
                .andExpect(status().isOk());
        assertTrue(batch(first).isActive());
        assertEquals(ImportStatus.ROLLED_BACK, batch(second).getStatus());
        assertEquals(2, jdbc.queryForObject("select count(*) from gcp_va_finding where lifecycle_state='OPEN' and uid in ('001','002')", Integer.class));
        mockMvc.perform(get("/api/reports/gcp-va/dashboard/date-coverage"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].pending").value(2));

        var output = new ByteArrayOutputStream();
        exports.writeExcel("gcp-va", new org.springframework.security.authentication.TestingAuthenticationToken(
                        "manohar.kaloni@transunion.com", "", "ROLE_ADMIN"),
                new com.company.vapt.finding.service.ReportExportService.Filters(null,null,null,null,null,null,null,null,null,null), output);
        try (var book = new XSSFWorkbook(new java.io.ByteArrayInputStream(output.toByteArray()))) {
            assertEquals(1, book.getNumberOfSheets());
            assertEquals(2, book.getSheet("Data").getLastRowNum());
        }
    }

    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
    void cancellingBeforeDispatchReleasesTheFileForAnotherUpload() throws Exception {
        var file = csvFile("file");
        var received = mockMvc.perform(multipart(GCP_IMPORTS).file(file).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andReturn();
        mockMvc.perform(post(GCP_IMPORTS + "/" + batch(received).getId() + "/cancel").with(csrf())
                        .contentType("application/json").content("{\"reason\":\"Wrong report date\"}"))
                .andExpect(status().isOk());
        assertEquals(ImportStatus.CANCELLED, batch(received).getStatus());
        mockMvc.perform(multipart(GCP_IMPORTS).file(file).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andDo(this::processQueued)
                .andExpect(result -> assertTrue(batch(result).isActive()));
    }
    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
    void dataOnlyExcelUsesOwnerMappingAndPublicJobNames() throws Exception {
        mockMvc.perform(multipart(GCP_IMPORTS).file(csvFile("file")).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andDo(this::processQueued)
                .andExpect(result -> assertTrue(batch(result).isActive()));
        String email = "scoped-report@example.test";
        jdbc.update("insert into app_user(email,password_hash,role,status,created_at,updated_at) values(?,'unused','USER','ACTIVE',now(),now())", email);
        jdbc.update("update gcp_va_finding set owner_email=? where uid='001'",email);
        var output = new ByteArrayOutputStream();
        exports.writeExcel("gcp-va",new org.springframework.security.authentication.TestingAuthenticationToken(email, "", "ROLE_USER"),
                new com.company.vapt.finding.service.ReportExportService.Filters(null,null,null,null,null,null,null,null,null,null),output);
        try (var book = new XSSFWorkbook(new java.io.ByteArrayInputStream(output.toByteArray()))) {
            assertEquals(1, book.getNumberOfSheets());
            assertEquals(1, book.getSheet("Data").getLastRowNum());
        }
        for (var type : com.company.vapt.report.domain.ReportType.values()) {
            String path = "/api/reports/" + type.name().replace('_','-') + "/exports/xlsx/jobs";
            var response = mockMvc.perform(post(path).with(csrf())).andExpect(status().isAccepted()).andReturn();
            String id = com.jayway.jsonpath.JsonPath.read(response.getResponse().getContentAsString(),"$.data.id");
            mockMvc.perform(get(path + "/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("QUEUED"));
            mockMvc.perform(post(path + "/" + id + "/cancel").with(csrf())).andExpect(status().isOk());
        }
    }
    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
    void uploadRequiresExplicitCompletenessAndRejectsFutureDates() throws Exception {
        mockMvc.perform(multipart(GCP_IMPORTS).file(csvFile("file")).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        mockMvc.perform(multipart(GCP_IMPORTS).file(csvFile("file"))
                .param("completeSnapshot", "true")
                .param("reportDate", com.company.vapt.common.time.TimezoneUtils.currentDate().plusDays(1).toString())
                .with(csrf())).andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
    void committedReportsKeepHistoryButCannotRerunEmptyStaging() throws Exception {
        var result = mockMvc.perform(multipart(GCP_IMPORTS).file(csvFile("file"))
                        .param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andDo(this::processQueued).andReturn();
        var committed = batch(result);
        assertTrue(committed.isActive());
        assertEquals(0L, jdbc.queryForObject("select count(*) from gcp_va_stage where batch_id=?", Long.class, committed.getId()));
        String path = GCP_IMPORTS + "/" + committed.getId() + "/enrichments";
        mockMvc.perform(post(path).param("rerun","true").with(csrf())).andExpect(status().isMethodNotAllowed());
        mockMvc.perform(get(path)).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(username = "manohar.kaloni@transunion.com", roles = "ADMIN")
    void bulkConfirmationAppliesTheExactPreviewAndRejectsReuseAfterChange() throws Exception {
        mockMvc.perform(multipart(GCP_IMPORTS).file(csvFile("file")).param("completeSnapshot", "true").with(csrf()))
                .andExpect(status().isAccepted()).andDo(this::processQueued)
                .andExpect(result -> assertTrue(batch(result).isActive()));
        jdbc.update("update gcp_va_finding set ip_address='192.0.2.19',application_name='Alpha',app_tag='Demo',display_name=case when uid='001' then 'selected-issue' else 'other' end");
        String group = "/api/reports/gcp-va/comments/";
        String filter = """
                {"ip":"192.0.2.19","application":"Alpha","appTag":"Demo","query":"selected-issue"}
                """.trim();
        var preview = mockMvc.perform(post(group + "bulk-preview").with(csrf())
                .contentType("application/json").content(filter))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.count").value(1)).andReturn();
        String revision = com.jayway.jsonpath.JsonPath.read(preview.getResponse().getContentAsString(), "$.data.revision");
        String change = """
                {"filter":%s,"revision":"%s","action":"REMEDIATION_DATE","selectedDate":"%s","comment":"Patch scheduled"}
                """.formatted(filter, revision, LocalDate.now().plusDays(7));
        mockMvc.perform(post(group + "bulk-remediation").with(csrf()).contentType("application/json").content(change))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.updatedCount").value(1));
        mockMvc.perform(post(group + "bulk-remediation").with(csrf()).contentType("application/json").content(change))
                .andExpect(status().isConflict());
        assertEquals(List.of("001"), jdbc.queryForList("select f.uid from gcp_va_finding f join gcp_va_remediation_action a on a.finding_id=f.id", String.class));
    }
}
