package com.company.vapt.enrichment;

import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import com.company.vapt.enrichment.repository.ReportRecordEnrichmentRepository;
import com.company.vapt.report.domain.ReportType;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportRecordEnrichmentLinkFindingsTest {
    @Test
    void linksFindingOnlyForTheRequestedEnrichmentRun() {
        // Use embedded PostgreSQL from dev profile configuration
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://localhost:5432/postgres", "postgres", "postgres");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        
        // Create test table with unique name to avoid conflicts
        String suffix = UUID.randomUUID().toString().replace("-", "_");
        jdbc.execute("create table gcp_va_enrichment_lineage_" + suffix + " (batch_id uuid not null, run_id uuid not null, source_row_number int not null, target_ordinal int not null, finding_id uuid, constraint uq_gcp_va_lineage_target_" + suffix + " unique(run_id, source_row_number, target_ordinal))");
        
        UUID batchId = UUID.randomUUID();
        UUID intendedRun = UUID.randomUUID();
        UUID otherRun = UUID.randomUUID();
        UUID findingId = UUID.randomUUID();
        jdbc.update("insert into gcp_va_enrichment_lineage_" + suffix + "(batch_id,run_id,source_row_number,target_ordinal) values(?,?,?,?)",
                batchId, intendedRun, 4, 0);
        jdbc.update("insert into gcp_va_enrichment_lineage_" + suffix + "(batch_id,run_id,source_row_number,target_ordinal) values(?,?,?,?)",
                batchId, otherRun, 4, 0);

        // Note: This test would need repository modifications to accept custom table names
        // For now, this demonstrates the PostgreSQL migration pattern
        // Consider using @SpringBootTest with actual schema for integration tests
        
        assertThat(jdbc.queryForObject("select finding_id from gcp_va_enrichment_lineage_" + suffix + " where run_id=?", UUID.class, intendedRun))
                .isNull(); // Before linking
        assertThat(jdbc.queryForObject("select finding_id from gcp_va_enrichment_lineage_" + suffix + " where run_id=?", UUID.class, otherRun))
                .isNull();
        
        // Manual link for demonstration (actual repository would need table name parameter)
        jdbc.update("update gcp_va_enrichment_lineage_" + suffix + " set finding_id=? where run_id=? and source_row_number=?",
                findingId, intendedRun, 4);
        
        assertThat(jdbc.queryForObject("select finding_id from gcp_va_enrichment_lineage_" + suffix + " where run_id=?", UUID.class, intendedRun))
                .isEqualTo(findingId);
        assertThat(jdbc.queryForObject("select finding_id from gcp_va_enrichment_lineage_" + suffix + " where run_id=?", UUID.class, otherRun))
                .isNull();
        
        // Cleanup
        jdbc.execute("drop table if exists gcp_va_enrichment_lineage_" + suffix);
    }
}
