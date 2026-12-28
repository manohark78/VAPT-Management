package com.company.vapt.performance;

import com.company.vapt.cmdb.service.CmdbManagementService;
import com.company.vapt.common.database.DatabaseCapabilities;
import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.finding.repository.FindingReadRepository;
import com.company.vapt.finding.service.UniversalDashboardCache;
import com.company.vapt.report.domain.ReportType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "vapt.import.worker-poll-ms=3600000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UniversalPerformanceTest {

    private static final Logger log = LoggerFactory.getLogger(UniversalPerformanceTest.class);
    private static final String ADMIN = "manohar.kaloni@transunion.com";

    @Autowired private MockMvc mvc;
    @Autowired private com.company.vapt.ingestion.service.ImportJobWorker worker;
    @Autowired private CmdbManagementService cmdb;
    @Autowired private DatabaseCapabilities dbCapabilities;
    @Autowired private UniversalDashboardCache dashboardCache;
    @Autowired private FindingReadRepository dataRepository;
    @Autowired private JdbcTemplate jdbc;

    @AfterEach
    void cleanup() {
        for (ReportType type : ReportType.values()) {
            String p = type.name();
            jdbc.update("DELETE FROM " + p + "_rca");
            jdbc.update("DELETE FROM " + p + "_comment_revision");
            jdbc.update("DELETE FROM " + p + "_comment");
            jdbc.update("DELETE FROM " + p + "_remediation_action");
            jdbc.update("DELETE FROM " + p + "_reconciliation");
            jdbc.update("DELETE FROM " + p + "_finding_change");
            jdbc.update("DELETE FROM " + p + "_batch_presence");
            jdbc.update("DELETE FROM " + p + "_enrichment_lineage_rows");
            jdbc.update("DELETE FROM " + p + "_stage");
            jdbc.update("DELETE FROM " + p + "_finding");
            jdbc.update("DELETE FROM import_" + p + "_batch_stage");
            jdbc.update("DELETE FROM import_" + p + "_batch");
        }
        jdbc.update("DELETE FROM asset_inventory");
        jdbc.update("DELETE FROM application_inventory");
        jdbc.update("DELETE FROM owner_email_mapping");
        jdbc.update("DELETE FROM cmdb_import_batch");
        dashboardCache.invalidateAll();
    }

    @Test
    void databaseCapabilitiesDetectsEngineAndAppliesOptimalSettings() {
        assertThat(dbCapabilities.getType()).isEqualTo(DatabaseCapabilities.DatabaseType.POSTGRESQL);
        assertThat(dbCapabilities.getOptimalEnrichmentThreads()).isGreaterThanOrEqualTo(2);
        assertThat(dbCapabilities.getOptimalChunkSize()).isGreaterThanOrEqualTo(1000);
        assertThat(dbCapabilities.getEnrichmentPageSize()).isBetween(5000, 10000);
    }

    @ParameterizedTest
    @EnumSource(ReportType.class)
    @WithMockUser(username = ADMIN, roles = "ADMIN")
    void allSixReportTypesEnrichCacheAndPaginateWithinTargets(ReportType type) throws Exception {
        int rows = Boolean.getBoolean("vapt.run-scale-test") ? 150_000 : 1_000;
        int cmdbHosts = Boolean.getBoolean("vapt.run-scale-test") ? 5_000 : 250;

        seedCmdb(type, cmdbHosts);
        byte[] csv = UniversalTestDataGenerator.generateReportCsv(type, rows);

        long importStart = System.currentTimeMillis();
        mvc.perform(multipart("/api/reports/" + type.name() + "/imports")
                        .file(new MockMultipartFile("file", type.name() + ".csv", "text/csv", csv))
                .param("completeSnapshot","true")
                        .with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.status").value("RECEIVED"))
                .andDo(result -> worker.dispatchNext());
        long importElapsed = System.currentTimeMillis() - importStart;
        long importTargetMs = 5 * 60 * 1000L;
        log.info("PERF {} import+enrich ({} rows): {}ms (target: {}ms, db: {})",
                type.name(), rows, importElapsed, importTargetMs, dbCapabilities.getType());
        assertThat(importElapsed).isLessThan(importTargetMs);

        Authentication auth = new TestingAuthenticationToken(ADMIN, "", "ROLE_ADMIN");

        long dashStart = System.currentTimeMillis();
        DashboardDto firstDash = dashboardCache.getDashboard(
                type.name(), null, null, null, null, null, null, null, auth);
        long firstDashMs = System.currentTimeMillis() - dashStart;
        assertThat(firstDash).isNotNull();
        assertThat(firstDashMs).isLessThan(1000L);

        long cachedDashStart = System.currentTimeMillis();
        DashboardDto cachedDash = dashboardCache.getDashboard(
                type.name(), null, null, null, null, null, null, null, auth);
        long cachedDashMs = System.currentTimeMillis() - cachedDashStart;
        assertThat(cachedDash).isSameAs(firstDash);
        assertThat(cachedDashMs).isLessThan(100L);

        long dataStart = System.currentTimeMillis();
        Page<FindingRowDto> page = dataRepository.findCurrentPage(
                type.name(), true, 1L, null, null, null, null, null, null, null, null, "observedAt", "desc", PageRequest.of(0, 100));
        long dataMs = System.currentTimeMillis() - dataStart;
        log.info("PERF {} dashboard={}ms cached={}ms dataPage={}ms (db: {})",
                type.name(), firstDashMs, cachedDashMs, dataMs, dbCapabilities.getType());
        assertThat(page.getContent()).isNotEmpty();
        assertThat(dataMs).isLessThan(500L);
    }

    @SuppressWarnings("unchecked")
    private void seedCmdb(ReportType type, int hostCount) {
        importCmdb("OWNER_EMAIL_MAPPING", UniversalTestDataGenerator.generateOwnerEmailCsv(50));
        if (type == ReportType.appsec_findings_pt) return;
        importCmdb("APPLICATION_INVENTORY", UniversalTestDataGenerator.generateAppInventoryCsv(20));
        if (type == ReportType.internal_va) {
            importCmdb("SERVER", UniversalTestDataGenerator.generateAssetCmdbCsv("srv", hostCount));
            importCmdb("NETWORK", UniversalTestDataGenerator.generateAssetCmdbCsv("net", 10));
            importCmdb("GCP", UniversalTestDataGenerator.generateAssetCmdbCsv("gcp", 10));
        } else if (type == ReportType.verizon_network_pt) {
            importCmdb("NETWORK", UniversalTestDataGenerator.generateAssetCmdbCsv("net", hostCount));
        } else {
            importCmdb("GCP", UniversalTestDataGenerator.generateAssetCmdbCsv("gcp", hostCount));
        }
    }

    @SuppressWarnings("unchecked")
    private void importCmdb(String dataset, byte[] csv) {
        MockMultipartFile file = new MockMultipartFile("file", dataset.toLowerCase() + ".csv", "text/csv", csv);
        Map<String, Object> draft = cmdb.beginUpload(dataset, file, ADMIN);
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) draft.get("candidates");
        Map<String, Object> first = candidates.getFirst();
        cmdb.confirm(
                UUID.fromString(draft.get("id").toString()),
                ((Number) first.get("sheetIndex")).intValue(),
                ((Number) first.get("headerRow")).intValue(),
                (Map<String, Integer>) first.get("suggestedMapping"),
                ADMIN);
    }
}
