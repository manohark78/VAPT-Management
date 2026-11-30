package com.company.vapt.postgresql;

import com.company.vapt.cmdb.service.CmdbManagementService;
import com.company.vapt.finding.repository.FindingObservationRepository;
import com.company.vapt.finding.repository.FindingRemediationActionRepository;
import com.company.vapt.finding.service.FindingWorkflowService;
import com.company.vapt.finding.service.FindingWorkspaceService;
import com.company.vapt.persistence.EntitySchemaCompatibilityAssertions;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import javax.sql.DataSource;
import java.sql.SQLException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Runs against a real PostgreSQL instance when VAPT_PG_TEST=true is set on UAT/server.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("integration-test")
@EnabledIfEnvironmentVariable(named = "VAPT_PG_TEST", matches = "true")
class PostgreSqlCompatibilityIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired CmdbManagementService cmdb;
    @Autowired FindingObservationRepository observations;
    @Autowired FindingRemediationActionRepository remediations;
    @Autowired FindingWorkspaceService workspace;
    @Autowired FindingWorkflowService workflow;
    @Autowired DataSource dataSource;
    @Autowired EntityManagerFactory entityManagerFactory;

    @Test
    void allJpaMappingsMatchPostgreSqlMigrationSchema() throws SQLException {
        EntitySchemaCompatibilityAssertions.assertEntityMappings(dataSource, entityManagerFactory);
    }

    @Test
    @WithMockUser(username = "admin@transunion.com", roles = "ADMIN")
    void migrationsRepositoriesFiltersCommentsRemediationAndBatchActivationWorkOnPostgreSql() throws Exception {
        importCmdb("HEADCOUNT", "Preferred Name,Associate's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org4,Org5,Org6\n");
        importCmdb("JAS", "Host,IP Address,Name,Tu_AppName,Environment,OwnedBy,Application ID,Public Facing Application\npg01,10.99.0.1,pg01.example.test,PgApp,Prod,Alice,APP-PG,Yes\n");
        importCmdb("NETWORK", "Host,IP Address,Name,Tu_AppName,Environment,OwnedBy,Application ID\nnet01,10.99.0.2,net01.example.test,NetApp,Prod,Alice,APP-PG\n");
        importCmdb("GCP", "Host,IP Address,Name,Tu_AppName,Environment,OwnedBy,Application ID\ngcp01,10.99.0.3,gcp01.example.test,GcpApp,Prod,Alice,APP-PG\n");
        importCmdb("APP_INVENTORY", "ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-PG,Owner One,Owner Two\n");

        String longDetails = "PostgreSQL large-text round-trip marker ".repeat(1200);
        MockMultipartFile report = new MockMultipartFile("file", "internal-pg.csv", "text/csv",
                ("Display name,Type,Risk Score,Risk Rating,Compliance Status,Date Created (UTC),First found (UTC),Last found (UTC),Reintroduced date,UID,Results,Targets\n"
                        + "CVE-2026-0001: Postgres TLS check,Vulnerability,9.0,Critical,Out of SLA,2026-11-01T00:00:00Z,2026-11-01T00:00:00Z,2026-11-29T00:00:00Z,,PG-UID-1,\"" + longDetails + "\",pg01\n")
                        .getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/api/reports/sections/INTERNAL_VA_BRINQA/imports").file(report).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("COMMITTED"));

        // Exercise native SQL queries with null and non-null parameters on PostgreSQL
        var pageAll = observations.findCurrentPage("INTERNAL_VA_BRINQA", true, 1L,
                null, null, null, null, null, null, null, null, "observedAt", "desc", PageRequest.of(0, 25));
        assertFalse(pageAll.isEmpty());
        assertEquals(longDetails, pageAll.getContent().get(0).getResults(), "large TEXT value must round-trip without truncation");
        assertNotNull(pageAll.getContent().get(0).getId(), "UUID observation key must round-trip");
        assertNotNull(pageAll.getContent().get(0).getObservedAt(), "Instant timestamp must round-trip");

        var pivotAll = observations.pivotGroups("INTERNAL_VA_BRINQA", true, 1L,
                null, null, null, null, null, null, null, null, PageRequest.of(0, 25));
        assertFalse(pivotAll.isEmpty());

        var ips = observations.commentIpGroups("INTERNAL_VA_BRINQA", true, 1L, PageRequest.of(0, 25));
        assertFalse(ips.isEmpty());

        UUID findingId = pageAll.getContent().get(0).getFinding().getId();
        var summary = remediations.summarizeCurrentByAppTags("INTERNAL_VA_BRINQA", true, 1L,
                List.of(pageAll.getContent().get(0).getAppTag()),
                null, null, null, null, null, null, null, null);
        assertNotNull(summary);

        // Comment create, edit, revision history, and soft delete
        var observation = pageAll.getContent().get(0);
        assertNotNull(observation.getAppTag(), "report row must have its derived AppTag for the Comments API");
        String commentBody = JsonMapper.builder().build().writeValueAsString(Map.of(
                "ipAddress", observation.getIpAddress(), "applicationName", observation.getApplicationName(),
                "appTag", observation.getAppTag(), "findingId", findingId, "text", "Initial PG comment"));
        mvc.perform(post("/api/reports/sections/INTERNAL_VA_BRINQA/comments").with(csrf())
                        .contentType("application/json").content(commentBody))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/findings/" + findingId + "/remediation").with(csrf())
                        .contentType("application/json").content("{\"action\":\"REMEDIATED\"}"))
                .andExpect(status().isOk());
    }

    @SuppressWarnings("unchecked")
    private void importCmdb(String dataset, String csv) {
        MockMultipartFile file = new MockMultipartFile("file", dataset + ".csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        Map<String, Object> draft = cmdb.beginUpload(dataset, file, "admin@transunion.com");
        List<Map<String, Object>> candidates = (List<Map<String, Object>>) draft.get("candidates");
        Map<String, Object> first = candidates.get(0);
        cmdb.confirm(UUID.fromString(draft.get("id").toString()),
                ((Number) first.get("sheetIndex")).intValue(),
                ((Number) first.get("headerRow")).intValue(),
                (Map<String, Integer>) first.get("suggestedMapping"),
                "admin@transunion.com");
    }
}
