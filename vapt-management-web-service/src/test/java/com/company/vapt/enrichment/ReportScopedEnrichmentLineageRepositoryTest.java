package com.company.vapt.enrichment;

import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.enrichment.entity.ReportRecordEnrichment;
import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import com.company.vapt.enrichment.repository.ReportRecordEnrichmentRepository;
import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingEvent;
import com.company.vapt.finding.domain.FindingEventType;
import com.company.vapt.finding.repository.FindingEventRepository;
import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.ReportImportRecord;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.entity.ReportSection;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({com.company.vapt.config.EmbeddedPostgresConfiguration.class, ImportBatchRepository.class, EnrichmentRunRepository.class, ReportRecordEnrichmentRepository.class, FindingEventRepository.class})
class ReportScopedEnrichmentLineageRepositoryTest {
    @Autowired ImportBatchRepository batches;
    @Autowired EnrichmentRunRepository runs;
    @Autowired ReportRecordEnrichmentRepository lineage;
    @Autowired FindingEventRepository events;
    @Autowired JdbcTemplate jdbc;

    @Test
    void preservesRunSummaryAndPerRowApiFieldsInReportTables() {
        UUID batchId=UUID.randomUUID();
        ReportSection section=new ReportSection("internal_va","Internal VA",null,ReconciliationType.UID_BASED,true);
        SourceFile file=new SourceFile(batchId,"report.csv","stored/report.dat",10,"text/csv","csv","b".repeat(64),"tester");
        ImportBatch batch=new ImportBatch(batchId,section,file);
        batch.setDiagnostics("{\"detectedContentType\":\"text/csv\"}");
        batch=batches.save(batch);
        EnrichmentRun run=new EnrichmentRun(UUID.randomUUID(),batch,UUID.randomUUID(),null,null,UUID.randomUUID(),UUID.randomUUID(),"actor","corr");
        run.addCounts(1,1,0,0);run.complete();runs.save(run);

        ReportImportRecord source=new ReportImportRecord(batch,7,"UID-7","{\"Targets\":\"web01\"}");
        lineage.saveAll(java.util.List.of(new ReportRecordEnrichment(run,source,0,"web01","HOSTNAME","MATCHED",
                "EXACT_HOSTNAME","HOST","web01","MATCHED","MATCHED","MATCHED",
                "{\"Hostname\":\"web01\"}","[]")));
        Finding finding=new Finding(UUID.randomUUID(),section,"UID-7",Instant.now());
        jdbc.update("insert into internal_va_finding (id,uid,lifecycle_state,created_at,updated_at) values (?,?,?,?,?)",
                finding.getId(),"UID-7","OPEN",java.sql.Timestamp.from(Instant.now()),java.sql.Timestamp.from(Instant.now()));
        for (FindingEventType type : FindingEventType.values())
            events.save(new FindingEvent(UUID.randomUUID(),finding,batch,source,type.name(),Instant.now(),"actor","synthetic test"));

        EnrichmentRun restored=runs.findById(run.getId()).orElseThrow();
        assertThat(restored.getImportBatch().getId()).isEqualTo(batchId);
        assertThat(restored.getProcessedRows()).isEqualTo(1);
        assertThat(restored.getStatus()).isEqualTo("COMPLETED");
        assertThat(restored.getImportBatch().getDiagnostics()).contains("text/csv");
        assertThat(lineage.findByEnrichmentRunIdOrderBySourceRowNumberAsc(run.getId(),PageRequest.of(0,10)))
                .hasSize(1).first().satisfies(row->{
                    assertThat(row.getSourceRowNumber()).isEqualTo(7);
                    assertThat(row.getTargetMatchStatus()).isEqualTo("MATCHED");
                    assertThat(row.getCandidateDetailsJson()).isEqualTo("[]");
                    assertThat(row.getSourceRecord().getId()).isNotNull();
                });
        assertThat(runs.findByImportBatchIdOrderByStartedAtDesc(batchId,PageRequest.of(0,10)).getTotalElements()).isEqualTo(1);
        assertThat(events.countByImportBatchId(batchId)).isEqualTo(FindingEventType.values().length);
        assertThat(events.findByFindingIdOrderByOccurredAtAsc(finding.getId()))
                .extracting(FindingEvent::getEventType).containsExactlyInAnyOrder(java.util.Arrays.stream(FindingEventType.values()).map(Enum::name).toArray(String[]::new));
    }
}
