package com.company.vapt.enrichment;

import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import com.company.vapt.enrichment.repository.ReportRecordEnrichmentRepository;
import com.company.vapt.report.domain.ReportType;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import(com.company.vapt.config.EmbeddedPostgresConfiguration.class)
class ReportRecordEnrichmentLinkFindingsTest {
    @Autowired JdbcTemplate jdbc;
    @Test
    void linksFindingOnlyForTheRequestedEnrichmentRun() {
        jdbc.execute("create temporary table gcp_va_enrichment_lineage_rows (batch_id uuid, run_id uuid, source_row_number int, target_ordinal int, finding_id uuid) on commit drop");
        UUID batchId = UUID.randomUUID();
        UUID intendedRun = UUID.randomUUID();
        UUID otherRun = UUID.randomUUID();
        UUID findingId = UUID.randomUUID();
        jdbc.update("insert into gcp_va_enrichment_lineage_rows(batch_id,run_id,source_row_number,target_ordinal) values(?,?,?,?)",
                batchId, intendedRun, 4, 0);
        jdbc.update("insert into gcp_va_enrichment_lineage_rows(batch_id,run_id,source_row_number,target_ordinal) values(?,?,?,?)",
                batchId, otherRun, 4, 0);

        assertThat(jdbc.queryForObject("select finding_id from gcp_va_enrichment_lineage_rows where run_id=?", UUID.class, intendedRun))
                .isNull(); // Before linking
        assertThat(jdbc.queryForObject("select finding_id from gcp_va_enrichment_lineage_rows where run_id=?", UUID.class, otherRun))
                .isNull();

        new ReportRecordEnrichmentRepository(new NamedParameterJdbcTemplate(jdbc), mock(EnrichmentRunRepository.class))
                .linkFindings(ReportType.gcp_va, intendedRun, batchId, Map.of(4, findingId));
        assertThat(jdbc.queryForObject("select finding_id from gcp_va_enrichment_lineage_rows where run_id=?", UUID.class, intendedRun))
                .isEqualTo(findingId);
        assertThat(jdbc.queryForObject("select finding_id from gcp_va_enrichment_lineage_rows where run_id=?", UUID.class, otherRun))
                .isNull();
    }
}
