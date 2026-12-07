package com.company.vapt.golden;

import com.company.vapt.cmdb.domain.CmdbDatasetType;
import com.company.vapt.cmdb.service.CmdbManagementService;
import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.enrichment.entity.ReportRecordEnrichment;
import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import com.company.vapt.enrichment.repository.ReportRecordEnrichmentRepository;
import com.company.vapt.report.domain.ReportType;
import tools.jackson.core.type.TypeReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.util.FileSystemUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Captures synthetic outputs from the unchanged import and enrichment pipeline.
 * Expected hostname outcomes are written from spec section 4.3, and assert that
 * matches use only an exact hostname or the first FQDN label.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class GoldenMasterCaptureTest {
    private static final String ADMIN = "golden-admin@transunion.com";
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Path STORAGE_ROOT = createTempStorage();
    private static final String DATABASE_NAME = "vapt_golden_" + UUID.randomUUID().toString().replace("-", "");

    @Autowired private MockMvc mvc;
    @Autowired private CmdbManagementService cmdb;
    @Autowired private EnrichmentRunRepository runs;
    @Autowired private ReportRecordEnrichmentRepository enrichmentResults;

    @DynamicPropertySource
    static void isolatedProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:" + DATABASE_NAME + ";DB_CLOSE_DELAY=-1");
        registry.add("vapt.storage.root-dir", () -> STORAGE_ROOT.toString());
    }

    @AfterAll
    static void removeOnlyThisTestStorage() throws IOException {
        FileSystemUtils.deleteRecursively(STORAGE_ROOT);
    }

    @Test
    @WithMockUser(username = ADMIN, roles = "ADMIN")
    void capturesSixSyntheticReportsAndSpecHostnameExpectations() throws Exception {
        Path golden = goldenDirectory();
        Path expected = golden.resolve("expected");
        Files.createDirectories(expected);

        // The current application still exposes three separate asset dataset keys. Select them
        // by their common field contract and current enum order; this avoids putting retired
        // dataset names into the new fixtures or establishing a second naming source of truth.
        List<CmdbDatasetType> assetTypes = java.util.Arrays.stream(CmdbDatasetType.values())
                .filter(type -> type.fields().containsAll(List.of("Host", "IP Address", "Name", "Application ID")))
                .toList();
        assertEquals(3, assetTypes.size(), "The unchanged app should expose three asset datasets");
        importCmdb(golden.resolve("server_inventory.csv"), assetTypes.get(0).name());
        importCmdb(golden.resolve("network_inventory.csv"), assetTypes.get(1).name());
        importCmdb(golden.resolve("gcp_inventory.csv"), assetTypes.get(2).name());
        importCmdb(golden.resolve("application_inventory.csv"), datasetWithKeyField("ApplicationId"));
        importCmdb(golden.resolve("owner_email_mapping.csv"), datasetWithKeyField("Associate's Email"));

        Map<String, ReportType> currentSections = currentSectionAdapters();
        Map<String, UUID> batchByReport = new LinkedHashMap<>();
        for (String reportType : List.of("internal_va", "gcp_va", "wiz_va", "verizon_network_pt",
                "verizon_gcp_pt", "appsec_findings_pt")) {
            ReportType currentSection = currentSections.get(reportType);
            byte[] bytes = Files.readAllBytes(golden.resolve(reportType + ".csv"));
            var response = mvc.perform(MockMvcRequestBuilders.multipart(
                            "/api/reports/" + currentSection.name() + "/imports")
                    .file(new MockMultipartFile("file", reportType + ".csv", "text/csv", bytes))
                    .param("completeSnapshot", "false")
                    .with(SecurityMockMvcRequestPostProcessors.user(ADMIN).roles("ADMIN"))
                    .with(csrf()))
                    .andExpect(status().isCreated())
                    .andReturn();
            String responseBody = response.getResponse().getContentAsString(StandardCharsets.UTF_8);
            UUID batchId = UUID.fromString(JSON.readTree(responseBody).path("data").path("id").asText());
            batchByReport.put(reportType, batchId);

            EnrichmentRun run = runs.findByImportBatchIdOrderByStartedAtDesc(batchId, PageRequest.of(0, 10))
                    .getContent().getFirst();
            List<ReportRecordEnrichment> rows = enrichmentResults
                    .findByEnrichmentRunIdOrderBySourceRowNumberAsc(run.getId(), PageRequest.of(0, 100))
                    .getContent();
            List<Map<String, Object>> captured = rows.stream().map(this::capturedRow).toList();
            Files.writeString(expected.resolve(reportType + ".json"),
                    JSON.writerWithDefaultPrettyPrinter().writeValueAsString(captured) + System.lineSeparator(),
                    StandardCharsets.UTF_8);
        }

        List<Map<String, Object>> hostnameExpectations = List.of(
                hostnameExpectation("SERVER01", "MATCHED", batchByReport.get("wiz_va")),
                hostnameExpectation("server02.company.com", "MATCHED", batchByReport.get("wiz_va")),
                hostnameExpectation("server03.company.com.", "MATCHED", batchByReport.get("wiz_va")),
                hostnameExpectation("server04.company-a.com", "UNMATCHED", batchByReport.get("wiz_va")));
        Files.writeString(expected.resolve("hostname_spec_4_3.json"),
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(hostnameExpectations) + System.lineSeparator(),
                StandardCharsets.UTF_8);

        List<ReportRecordEnrichment> wizRows = resultsFor(batchByReport.get("wiz_va"));
        assertEquals("MATCHED", resultFor(wizRows, "SERVER01").getTargetMatchStatus());
        assertEquals("MATCHED", resultFor(wizRows, "server02.company.com").getTargetMatchStatus());
        assertEquals("MATCHED", resultFor(wizRows, "server03.company.com.").getTargetMatchStatus());
        // This is intentionally spec-derived. The unchanged implementation currently matches
        // the Host short name even though the two FQDNs have different DNS suffixes.
        assertEquals("UNMATCHED", resultFor(wizRows, "server04.company-a.com").getTargetMatchStatus());

        ReportRecordEnrichment ambiguous = resultFor(wizRows, "ambig-host");
        assertEquals("AMBIGUOUS", ambiguous.getTargetMatchStatus());
        ReportRecordEnrichment missingReferences = resultFor(wizRows, "missing-owner-host");
        assertEquals("MATCHED", missingReferences.getTargetMatchStatus());
        Map<String, Object> missingValues = readMap(missingReferences.getEnrichedValuesJson());
        assertEquals("Unidentified", nested(missingValues, "ownerEmailMapping", "Email"));
        assertEquals("Unidentified", nested(missingValues, "applicationInventory", "Plan Application Owner 1"));

        List<Map<String, Object>> wizSourceRows = wizRows.stream().map(this::sourceValues).toList();
        assertEquals("0000123", findSourceRow(wizSourceRows, "0000123").get("UID"));
        assertEquals("Plain vulnerability name", sourceByDisplayName(wizSourceRows,
                "Plain vulnerability name for AppTag").get("AppTags"));
        assertEquals("Remote code execution", sourceByDisplayName(wizSourceRows,
                "CVE-2025-0001: Remote code execution issue").get("AppTags"));
        assertEquals("Microsoft", sourceByDisplayName(wizSourceRows,
                "Microsoft CVE-2025-0002: update required").get("AppTags"));
        assertEquals("Vendor CVE 2025", sourceByDisplayName(wizSourceRows,
                "Vendor CVE 2025: Memory corruption").get("AppTags"));
        assertEquals("Cisco CVE-2025-0003", sourceByDisplayName(wizSourceRows,
                "Cisco CVE-2025-0003: privilege escalation").get("AppTags"));
        assertEquals("Others", sourceByDisplayName(wizSourceRows,
                "Vendor: ordinary issue without marker").get("AppTags"));

        List<Map<String, Object>> internalRows = JSON.readValue(
                Files.readString(expected.resolve("internal_va.json")), new TypeReference<>() { });
        assertEquals(51, internalRows.size(), "The current parser consumes the synthetic footer as a row");
        assertTrue(internalRows.stream().anyMatch(row -> "".equals(row.get("sourceIdentity"))));
    }

    private void importCmdb(Path file, String datasetKey) throws Exception {
        MockMultipartFile upload = new MockMultipartFile("file", file.getFileName().toString(), "text/csv",
                Files.readAllBytes(file));
        Map<String, Object> draft = cmdb.beginUpload(datasetKey, upload, ADMIN);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) draft.get("candidates");
        Map<String, Object> candidate = candidates.getFirst();
        @SuppressWarnings("unchecked")
        Map<String, Integer> mapping = (Map<String, Integer>) candidate.get("suggestedMapping");
        Map<String, Object> ready = cmdb.confirm(UUID.fromString(draft.get("id").toString()),
                ((Number) candidate.get("sheetIndex")).intValue(),
                ((Number) candidate.get("headerRow")).intValue(), mapping, ADMIN);
        assertEquals("READY", ready.get("status"));
    }

    private String datasetWithKeyField(String keyField) {
        return java.util.Arrays.stream(CmdbDatasetType.values())
                .filter(type -> type.keyField().equals(keyField))
                .findFirst().orElseThrow().name();
    }

    private Map<String, ReportType> currentSectionAdapters() {
        Map<String, ReportType> map = new LinkedHashMap<>();
        ReportType[] values = ReportType.values();
        map.put("gcp_va", values[0]);
        map.put("internal_va", java.util.Arrays.stream(values).filter(v -> v.getDisplayName().contains("Internal")).findFirst().orElseThrow());
        map.put("wiz_va", java.util.Arrays.stream(values).filter(v -> v.getDisplayName().equals("Wiz")).findFirst().orElseThrow());
        map.put("verizon_network_pt", java.util.Arrays.stream(values).filter(v -> v.getDisplayName().contains("Network")).findFirst().orElseThrow());
        map.put("verizon_gcp_pt", java.util.Arrays.stream(values).filter(v -> v.getDisplayName().contains("GCP")).findFirst().orElseThrow());
        map.put("appsec_findings_pt", java.util.Arrays.stream(values).filter(v -> v.getDisplayName().startsWith("AppSec")).findFirst().orElseThrow());
        return map;
    }

    private Map<String, Object> capturedRow(ReportRecordEnrichment row) {
        Map<String, Object> captured = new LinkedHashMap<>();
        captured.put("sourceRowNumber", row.getSourceRowNumber());
        captured.put("sourceIdentity", row.getSourceRecord().getSourceIdentity());
        captured.put("sourceValues", sourceValues(row));
        captured.put("originalTarget", row.getOriginalTarget());
        captured.put("targetType", row.getTargetType());
        captured.put("targetMatchStatus", row.getTargetMatchStatus());
        captured.put("matchReason", row.getMatchReason());
        captured.put("matchMethod", row.getMatchMethod());
        captured.put("ownerResolutionStatus", row.getOwnerResolutionStatus());
        captured.put("applicationResolutionStatus", row.getApplicationResolutionStatus());
        Map<String, Object> values = readMap(row.getEnrichedValuesJson());
        renameMapKey(values, "server", "assetInventory");
        renameMapKey(values, "ownerEmailMapping", "ownerEmailMapping");
        captured.put("enrichedValues", values);
        captured.put("candidates", readMap(row.getCandidateDetailsJson()));
        return captured;
    }

    private void renameMapKey(Map<String, Object> map, String oldKey, String newKey) {
        if (map.containsKey(oldKey)) map.put(newKey, map.remove(oldKey));
    }

    private List<ReportRecordEnrichment> resultsFor(UUID batchId) {
        EnrichmentRun run = runs.findByImportBatchIdOrderByStartedAtDesc(batchId, PageRequest.of(0, 10))
                .getContent().getFirst();
        return enrichmentResults.findByEnrichmentRunIdOrderBySourceRowNumberAsc(run.getId(), PageRequest.of(0, 100))
                .getContent();
    }

    private ReportRecordEnrichment resultFor(List<ReportRecordEnrichment> rows, String target) {
        return rows.stream().filter(row -> target.equals(row.getOriginalTarget())).findFirst().orElseThrow();
    }

    private Map<String, Object> sourceValues(ReportRecordEnrichment row) {
        return readMap(row.getSourceRecord().getSourceValues());
    }

    private Map<String, Object> findSourceRow(List<Map<String, Object>> rows, String uid) {
        return rows.stream().filter(row -> uid.equals(row.get("UID"))).findFirst().orElseThrow();
    }

    private Map<String, Object> sourceByDisplayName(List<Map<String, Object>> rows, String displayName) {
        return rows.stream().filter(row -> displayName.equals(row.get("Display name"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private Object nested(Map<String, Object> map, String key, String child) {
        return ((Map<String, Object>) map.get(key)).get(child);
    }

    private Map<String, Object> readMap(String json) {
        try {
            return JSON.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (Exception failure) {
            throw new IllegalStateException("Captured enrichment JSON could not be read", failure);
        }
    }

    private static Path goldenDirectory() {
        Path current = Path.of("").toAbsolutePath();
        for (Path candidate = current; candidate != null; candidate = candidate.getParent()) {
            Path backend = candidate.resolve("backend/src/test/resources/golden");
            if (Files.isDirectory(backend)) return backend;
            Path module = candidate.resolve("src/test/resources/golden");
            if (Files.isDirectory(module)) return module;
        }
        throw new IllegalStateException("Could not locate backend/src/test/resources/golden from the IDE working directory");
    }

    private static Path createTempStorage() {
        try {
            return Files.createTempDirectory("vapt-golden-capture-");
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private Map<String, Object> hostnameExpectation(String target, String specStatus, UUID batchId) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("batchId", batchId.toString());
        row.put("target", target);
        row.put("expectedBySpec4_3", specStatus);
        return row;
    }
}


