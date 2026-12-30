package com.company.vapt.ingestion;

import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.ImportBatchStage;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.domain.StageStatus;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.repository.ImportBatchStageRepository;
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
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({com.company.vapt.config.EmbeddedPostgresConfiguration.class, ImportBatchRepository.class, ImportBatchStageRepository.class, ReportImportRecordRepository.class, ReportRecordPersistenceService.class})
class ReportStagePersistenceRepositoryTest {
    @Autowired ImportBatchRepository batches;
    @Autowired ImportBatchStageRepository stages;
    @Autowired ReportImportRecordRepository records;
    @Autowired ReportRecordPersistenceService persistence;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void stageInsertReturnsOnlyItsGeneratedIdentityKey() {
        UUID id = UUID.randomUUID();
        ReportSection section = new ReportSection("internal_va", "Internal VA", null, ReconciliationType.UID_BASED, true);
        ImportBatch batch = batches.save(new ImportBatch(id, section,
                new SourceFile(id, "synthetic.csv", "stored/stage.csv", 10, "text/csv", "csv",
                        UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""), "synthetic-test")));
        Instant now = Instant.now();

        ImportBatchStage saved = stages.save(new ImportBatchStage(batch, "STAGING", StageStatus.COMPLETED, 12, now, now, "ok"));

        assertThat(saved.getId()).isNotNull().isPositive();
        assertThat(stages.findByBatchIdAndStage(id, "STAGING")).get().extracting(ImportBatchStage::getId)
                .isEqualTo(saved.getId());
    }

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
            String specialText = "web01\t\\N\r\n\"München\"";
            persistence.saveChunk(id, java.util.List.of(new ReportRecordPersistenceService.SourceRow(7, identity,
                    Map.of("Targets", specialText, "Risk Rating", "High", "Display Name", "Synthetic"))));
            var sourceFields = jdbc.queryForMap("select targets, title from " + type.name() + "_stage where batch_id=?", id);
            assertThat(sourceFields.get("targets")).isEqualTo(specialText);
            assertThat(sourceFields.get("title")).isNull();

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

    @Test
    void partialRowsMergeIntoCompleteStageWithCompleteRowsAndEarlierPartialWinning() {
        UUID completeId = UUID.randomUUID();
        UUID partialOneId = UUID.randomUUID();
        UUID partialTwoId = UUID.randomUUID();
        ReportSection section = new ReportSection("internal_va", "Internal VA", null, ReconciliationType.UID_BASED, true);
        batches.save(batch(completeId, section, "complete.csv"));
        batches.save(batch(partialOneId, section, "part-one.csv"));
        batches.save(batch(partialTwoId, section, "part-two.csv"));
        persistence.saveChunk(completeId, java.util.List.of(
                new ReportRecordPersistenceService.SourceRow(1, "C", Map.of("Title", "complete-wins")),
                new ReportRecordPersistenceService.SourceRow(2, "D", Map.of("Title", "complete-only"))));
        persistence.saveChunk(partialOneId, java.util.List.of(
                new ReportRecordPersistenceService.SourceRow(1, "A", Map.of("Title", "partial-one")),
                new ReportRecordPersistenceService.SourceRow(2, "B", Map.of("Title", "partial-one-wins")),
                new ReportRecordPersistenceService.SourceRow(3, "B", Map.of("Title", "same-file-duplicate"))));
        persistence.saveChunk(partialTwoId, java.util.List.of(
                new ReportRecordPersistenceService.SourceRow(1, "B", Map.of("Title", "later-partial-loses")),
                new ReportRecordPersistenceService.SourceRow(2, "C", Map.of("Title", "complete-duplicate"))));

        int appended = persistence.appendPartialBatches(completeId, java.util.List.of(partialOneId, partialTwoId));

        assertThat(appended).isEqualTo(3);
        assertThat(records.findByImportBatchIdOrderBySourceRowNumber(completeId))
                .extracting(com.company.vapt.ingestion.entity.ReportImportRecord::getSourceIdentity)
                .containsExactly("C", "D", "A", "B", "B");
    }

    private ImportBatch batch(UUID id, ReportSection section, String filename) {
        return new ImportBatch(id, section, new SourceFile(id, filename, "stored/" + filename, 10,
                "text/csv", "csv", UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", ""), "synthetic-test"));
    }
}
