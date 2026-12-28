package com.company.vapt.ingestion;

import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.domain.StageStatus;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.ImportBatchStage;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.repository.ImportBatchStageRepository;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.entity.ReportSection;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import com.company.vapt.config.EmbeddedPostgresConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({EmbeddedPostgresConfiguration.class, ImportBatchRepository.class, ImportBatchStageRepository.class})
class PerReportImportBatchRepositoryTest {
    @Autowired ImportBatchRepository batches;
    @Autowired ImportBatchStageRepository stages;
    @Autowired JdbcTemplate jdbc;

    @Test
    void persistsBatchAndTimelineOnlyInItsReportFamily() {
        UUID id = UUID.randomUUID();
        String hash = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        ReportSection section = new ReportSection("internal_va", "Internal VA", null, ReconciliationType.UID_BASED, true);
        SourceFile file = new SourceFile(id, "scan.csv", "stored/scan.csv", 12L, "text/csv", "csv", hash, "test-user");
        ImportBatch initial = new ImportBatch(id, section, file);
        initial.setDiagnostics("{\"detectedContentType\":\"text/csv\"}");
        ImportBatch batch = batches.save(initial);
        batch.setStatus(ImportStatus.VALIDATING);
        batches.save(batch);

        assertThat(batches.findByReportTypeAndActiveTrue("internal_va")).isEmpty();
        assertThat(batches.findByReportTypeOrderByCreatedAtDesc("internal_va", org.springframework.data.domain.PageRequest.of(0, 10)))
                .hasSize(1).first().satisfies(found -> {
                    assertThat(found.getStatus()).isEqualTo(ImportStatus.VALIDATING);
                    assertThat(found.getSourceFile().getId()).isEqualTo(id);
                    assertThat(found.getSourceFile().getContentType()).isEqualTo("text/csv");
                });
        assertThat(batches.findByReportTypeOrderByCreatedAtDesc("gcp_va", org.springframework.data.domain.PageRequest.of(0, 10))).isEmpty();

        Instant now = Instant.now();
        ImportBatchStage saved = stages.save(new ImportBatchStage(batch, "PARSE", StageStatus.COMPLETED, 7L, now, now, "ok"));
        assertThat(saved.getId()).isNotNull();
        assertThat(stages.findByBatchIdOrderByIdAsc(id)).singleElement()
                .satisfies(stage -> assertThat(stage.getStage()).isEqualTo("PARSE"));
    }

    @Test
    void completeOnlyHistoryFilterExcludesPartialUploadsAndAllowsSameDateBatches() {
        ReportSection section = new ReportSection("gcp_va", "GCP VA", null, ReconciliationType.UID_BASED, true);
        java.time.LocalDate date = java.time.LocalDate.now();
        ImportBatch partial = batch(section, hash(), "partial.csv");
        partial.setReportDate(date);
        partial.setCompleteSnapshot(false);
        ImportBatch complete = batch(section, hash(), "complete.csv");
        complete.setReportDate(date);
        complete.setCompleteSnapshot(true);
        batches.save(partial);
        batches.save(complete);

        var all = batches.findByReportTypeAndStatusAndCompleteSnapshotOrderByCreatedAtDesc(
                "gcp_va", null, false, org.springframework.data.domain.PageRequest.of(0, 10));
        var completeOnly = batches.findByReportTypeAndStatusAndCompleteSnapshotOrderByCreatedAtDesc(
                "gcp_va", null, true, org.springframework.data.domain.PageRequest.of(0, 10));
        assertThat(all.getContent()).hasSize(2);
        assertThat(completeOnly.getContent()).singleElement().satisfies(batch -> {
            assertThat(batch.isCompleteSnapshot()).isTrue();
            assertThat(batch.getReportDate()).isEqualTo(date);
        });
    }

    private String hash() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    @Test
    void uniqueHashLockBlocksDuplicatesAndIsReleasedAfterFailure() {
        String hash = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        ReportSection section = new ReportSection("gcp_va", "GCP VA", null, ReconciliationType.UID_BASED, true);
        ImportBatch first = new ImportBatch(UUID.randomUUID(), section,
                new SourceFile(UUID.randomUUID(), "one.csv", "stored/one.csv", 10, "text/csv", "csv", hash, "test"));
        first.setReportDate(java.time.LocalDate.of(2026,1,2));
        batches.save(first);
        ImportBatch duplicate = new ImportBatch(UUID.randomUUID(), section,
                new SourceFile(UUID.randomUUID(), "renamed.csv", "stored/two.csv", 10, "text/csv", "csv", hash, "test"));
        duplicate.setReportDate(first.getReportDate());
        assertDuplicateSaveInIsolatedTransaction(duplicate);

        first.markFailed("failed", "test");
        batches.save(first);
        ImportBatch retry = batches.save(duplicate);
        assertThat(retry).isNotNull();

        ImportBatch cancelledRetry = new ImportBatch(UUID.randomUUID(), section,
                new SourceFile(UUID.randomUUID(), "again.csv", "stored/three.csv", 10, "text/csv", "csv", hash, "test"));
        cancelledRetry.setReportDate(first.getReportDate());
        assertDuplicateSaveInIsolatedTransaction(cancelledRetry);
        retry.markCancelled("test cancellation");
        batches.save(retry);
        assertThat(batches.save(cancelledRetry)).isNotNull();
    }

    @Test
    void concurrentUploadAttemptsHaveOnlyOneHashLockWinner() throws Exception {
        String hash = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        ReportSection section = new ReportSection("wiz_va", "Wiz VA", null, ReconciliationType.UID_BASED, true);
        ImportBatch one = batch(section, hash, "first.csv");
        ImportBatch two = batch(section, hash, "renamed.csv");
        one.setReportDate(java.time.LocalDate.of(2026,1,3));
        two.setReportDate(one.getReportDate());
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> trySave(one, start));
            var second = pool.submit(() -> trySave(two, start));
            start.countDown();
            int winners = (first.get(10, TimeUnit.SECONDS) ? 1 : 0) + (second.get(10, TimeUnit.SECONDS) ? 1 : 0);
            assertThat(winners).isEqualTo(1);
        }
    }

    private boolean trySave(ImportBatch batch, CountDownLatch start) throws InterruptedException {
        start.await();
        try { batches.save(batch); return true; }
        catch (org.springframework.dao.DataIntegrityViolationException duplicate) { return false; }
    }

    private void assertDuplicateSaveInIsolatedTransaction(ImportBatch duplicate) {
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            var savepoint = connection.setSavepoint();
            try {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> batches.save(duplicate))
                        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            } finally {
                connection.rollback(savepoint);
                connection.releaseSavepoint(savepoint);
            }
            return null;
        });
    }

    private ImportBatch batch(ReportSection section, String hash, String filename) {
        return new ImportBatch(UUID.randomUUID(), section,
                new SourceFile(UUID.randomUUID(), filename, "stored/" + UUID.randomUUID() + ".dat", 10,
                        "text/csv", "csv", hash, "test"));
    }
}
