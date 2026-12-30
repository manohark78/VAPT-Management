package com.company.vapt.finding;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingEvent;
import com.company.vapt.finding.entity.FindingSnapshotValues;
import com.company.vapt.finding.repository.FindingEventRepository;
import com.company.vapt.finding.repository.ReportFindingRepository;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.entity.ReportSection;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({com.company.vapt.config.EmbeddedPostgresConfiguration.class, ReportFindingRepository.class, ImportBatchRepository.class, FindingEventRepository.class})
class ReportFindingPersistenceRepositoryTest {
    @Autowired ReportFindingRepository findings;
    @Autowired ImportBatchRepository batches;
    @Autowired FindingEventRepository events;
    @Autowired JdbcTemplate jdbc;

    @Test
    void createsIndependentCurrentFindingsAcrossAllSixReportFamilies() {
        for (ReportType type : ReportType.values()) {
            UUID id = UUID.randomUUID();
            ImportBatch batch = batch(type);
            Finding finding = finding(type, id, "SAME-UID");
            findings.applyBatch(type, batch.getId(), finding, snapshot("High", "old"), "BASELINE", null);
            assertThat(jdbc.queryForObject("select count(*) from " + type.name() + "_finding where id=?", Integer.class, id)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from " + type.name() + "_batch_presence where finding_id=?", Integer.class, id)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select " + type.getIdentityColumn() + " from " + type.name() + "_finding where id=?", String.class, id))
                    .isEqualTo("SAME-UID");
        }
        assertThat(findings.findByIdentityIn(ReportType.internal_va, List.of("SAME-UID"))).hasSize(1);
        assertThat(findings.findByIdentityIn(ReportType.gcp_va, List.of("SAME-UID"))).hasSize(1);
        assertThat(findings.findByIdentityIn(ReportType.appsec_findings_pt, List.of("SAME-UID"))).hasSize(1);
    }

    @Test
    void appSecStoresRecordIdAndUpdateWritesFieldHistoryAndPresence() {
        ReportType type = ReportType.appsec_findings_pt;
        UUID id = UUID.randomUUID();
        UUID firstBatch = batch(type).getId(), secondBatch = batch(type).getId();
        UUID firstEnrichmentRun = UUID.randomUUID(), secondEnrichmentRun = UUID.randomUUID();
        Finding finding = finding(type, id, "REC-777");
        findings.applyBatch(type, firstBatch, finding, snapshot("High", "before"), "BASELINE", firstEnrichmentRun);
        Finding loaded = findings.findByIdentityIn(type, List.of("REC-777")).getFirst();
        findings.applyBatch(type, secondBatch, loaded, snapshot("Critical", "after"), "CARRIED", secondEnrichmentRun);

        assertThat(jdbc.queryForObject("select record_id from appsec_findings_pt_finding where id=?", String.class, id)).isEqualTo("REC-777");
        assertThat(jdbc.queryForObject("select uid from appsec_findings_pt_finding where id=?", String.class, id)).isNull();
        assertThat(jdbc.queryForObject("select risk_rating from appsec_findings_pt_finding where id=?", String.class, id)).isEqualTo("Critical");
        assertThat(jdbc.queryForObject("select count(*) from appsec_findings_pt_batch_presence where finding_id=?", Integer.class, id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from appsec_findings_pt_finding_change where finding_id=? and field_name='risk_rating'", Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select enrichment_run_id from appsec_findings_pt_finding where id=?", UUID.class, id))
                .isEqualTo(secondEnrichmentRun);
        assertThat(jdbc.queryForObject("select new_value from appsec_findings_pt_finding_change where finding_id=? and field_name='enrichment_run_id'",
                String.class, id)).isEqualTo(secondEnrichmentRun.toString());
    }

    @Test
    void reportReconciliationEventReferencesTheReportSpecificFinding() {
        ReportType type = ReportType.internal_va;
        UUID id = UUID.randomUUID();
        ReportSection section = section(type);
        ImportBatch batch = batches.save(new ImportBatch(UUID.randomUUID(), section,
                new SourceFile(UUID.randomUUID(), "synthetic.csv", "stored/event.csv", 10, "text/csv", "csv",
                        hash(), "synthetic-test")));
        Finding finding = finding(type, id, "EVT-1");
        findings.applyBatch(type, batch.getId(), finding, snapshot("High", "event"), "NEW", null);
        events.save(new FindingEvent(UUID.randomUUID(), finding, batch, null, "NEW", Instant.now(), "tester", null));
        assertThat(events.countByImportBatchId(batch.getId())).isEqualTo(1);
    }

    private Finding finding(ReportType type, UUID id, String identity) {
        return new Finding(id, section(type), identity, Instant.now());
    }

    private ImportBatch batch(ReportType type) {
        UUID id=UUID.randomUUID();
        return batches.save(new ImportBatch(id,section(type),new SourceFile(id,"synthetic.csv","stored/"+id+".csv",10,
                "text/csv","csv",hash(),"synthetic-test")));
    }

    private ReportSection section(ReportType type) {
        return new ReportSection(type.name(), type.getDisplayName(), type.getDescription(), type.getReconciliationType(), true);
    }

    private static String hash() { return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""); }

    private FindingSnapshotValues snapshot(String risk, String source) {
        return new FindingSnapshotValues("{\"Targets\":\"host\",\"Primary Owner\":\"Owner\",\"Title\":\"Title\"}",
                risk, "8.0", null, "High", null, null, source, "host", "Synthetic finding", "App",
                null, "App", "Prod", "Owner", "APP-1", null, null, "owner@example.test", null, null, null,
                null, null, null, null);
    }
}
