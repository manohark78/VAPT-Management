package com.company.vapt.ingestion;

import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.repository.ReportImportRecordRepository;
import com.company.vapt.ingestion.service.ReportRecordPersistenceService;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.entity.ReportSection;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({ImportBatchRepository.class, ReportImportRecordRepository.class, ReportRecordPersistenceService.class})
class ReportStagePersistenceRepositoryTest {
    @Autowired ImportBatchRepository batches;
    @Autowired ReportImportRecordRepository records;
    @Autowired ReportRecordPersistenceService persistence;

    @Test
    void stagesRowsInEachCanonicalFamilyAndUsesTheCorrectIdentityColumn() {
        for (ReportType type : ReportType.values()) {
            UUID id = UUID.randomUUID();
            ReconciliationType identityType = type.getReconciliationType();
            ReportSection section = new ReportSection(type.name(), type.getDisplayName(), null, identityType, true);
            String hash = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
            ImportBatch batch = batches.save(new ImportBatch(id, section,
                    new SourceFile(id, "synthetic.xlsx", "stored/synthetic.xlsx", 10, "application/octet-stream",
                            "xlsx", hash, "synthetic-test")));
            String identity = type == ReportType.appsec_findings_pt ? "REC-" + type.name() : "UID-" + type.name();
            persistence.saveChunk(id, java.util.List.of(new ReportRecordPersistenceService.SourceRow(7, identity,
                    Map.of("Targets", "web01", "Risk Rating", "High", "Display Name", "Synthetic"))));

            var row = records.findByImportBatchIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                    id, 0, PageRequest.of(0, 5));
            assertThat(row).singleElement().satisfies(staged -> {
                assertThat(staged.getSourceIdentity()).isEqualTo(identity);
                assertThat(staged.getSourceValues()).contains("web01");
                assertThat(staged.getId()).isEqualTo(com.company.vapt.ingestion.entity.ReportImportRecord.sourceId(id, 7));
            });
        }
    }

    @Test
    void stageRowsAreDeletedAfterTheImportLifecycleNoLegacyRawRowTableIsUsed() {
        UUID id = UUID.randomUUID();
        ReportSection section = new ReportSection("internal_va", "Internal VA", null, ReconciliationType.UID_BASED, true);
        ImportBatch batch = batches.save(new ImportBatch(id, section,
                new SourceFile(id, "synthetic.csv", "stored/synthetic.csv", 10, "text/csv", "csv",
                        UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""), "synthetic-test")));
        persistence.saveChunk(id, java.util.List.of(new ReportRecordPersistenceService.SourceRow(2, "UID-2", Map.of("Targets", "web02"))));
        assertThat(records.countByImportBatchId(id)).isEqualTo(1);
        persistence.deleteBatchRows(id);
        assertThat(records.countByImportBatchId(id)).isZero();
        assertThat(records.count()).isZero();
    }

    @Test
    void duplicateUidOutcomeRetainsOnlyRowIdentityAndNotSourcePayload() {
        UUID id = UUID.randomUUID();
        ReportSection section = new ReportSection("wiz_va", "Wiz", null, ReconciliationType.UID_BASED, true);
        batches.save(new ImportBatch(id, section,
                new SourceFile(id, "synthetic.csv", "stored/duplicates.csv", 10, "text/csv", "csv",
                        UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""), "synthetic-test")));
        persistence.saveChunk(id, java.util.List.of(
                new ReportRecordPersistenceService.SourceRow(3, "DUP-7", Map.of("Targets", "secret-target-1")),
                new ReportRecordPersistenceService.SourceRow(4, "DUP-7", Map.of("Targets", "secret-target-2"))));
        assertThat(persistence.scrubDuplicateRows(id)).isEqualTo(2);
        var rows = records.findByImportBatchIdOrderBySourceRowNumber(id);
        assertThat(rows).hasSize(2).allSatisfy(row -> {
            assertThat(row.getSourceIdentity()).isEqualTo("DUP-7");
            assertThat(row.getSourceValues()).contains("DUPLICATE_UID").doesNotContain("secret-target");
        });
    }
}
