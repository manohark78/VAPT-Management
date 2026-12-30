package com.company.vapt.ingestion.service;

import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.common.coordination.DatabaseAdvisoryLock;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.storage.StoredFile;
import com.company.vapt.report.domain.ReportType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

/** Durable import queue dispatcher. RECEIVED batches survive web requests and application restarts. */
@Component
public class ImportJobWorker {
    private static final Logger log = LoggerFactory.getLogger(ImportJobWorker.class);
    private final ImportBatchRepository batches;
    private final ReportIngestionService ingestion;
    private final ImportBatchService batchService;
    private final DatabaseAdvisoryLock workerLock;
    private final AtomicBoolean running = new AtomicBoolean();

    public ImportJobWorker(ImportBatchRepository batches, ReportIngestionService ingestion, ImportBatchService batchService,
            DatabaseAdvisoryLock workerLock) {
        this.batches = batches;
        this.ingestion = ingestion;
        this.batchService = batchService;
        this.workerLock = workerLock;
    }

    @Scheduled(fixedDelayString = "${vapt.import.worker-poll-ms:1500}")
    public void dispatchNext() {
        if (!running.compareAndSet(false, true)) return;
        try (DatabaseAdvisoryLock.Lease lease = workerLock.tryAcquire("vapt:import-worker")) {
            if (lease == null) return;
            int requeued = batches.requeueStaleBatches(Instant.now().minus(Duration.ofMinutes(15)));
            if (requeued > 0) log.warn("Requeued {} interrupted imports from their retained source files", requeued);
            for (ReportType type : ReportType.values()) {
                var claimed = batches.claimNextReceivedBatch(type.name());
                if (claimed.isEmpty()) continue;
                ImportBatch batch = claimed.get();
                var source = batch.getSourceFile();
                try {
                    StoredFile file = new StoredFile(source.getId(), source.getOriginalFilename(), source.getStoragePath(),
                            source.getFileSizeBytes(), source.getContentType(), source.getFileExtension(),
                            source.getSha256Checksum(), source.getUploadedBy(), source.getUploadedAt());
                    ingestion.process(batch, file);
                } catch (Exception failure) {
                    log.error("Persistent import job failed: batchId={} reportType={}", batch.getId(), type.name(), failure);
                    try {
                        var latest = batches.findById(batch.getId()).orElse(batch);
                        if (!latest.getStatus().isTerminal()) batchService.failBatch(batch.getId(),
                                "Import processing failed. Review the batch diagnostics before retrying.",
                                failure.getClass().getSimpleName(), "VALIDATING", 0);
                    } catch (Exception persistFailure) {
                        log.error("Could not persist import worker failure: batchId={}", batch.getId(), persistFailure);
                    }
                }
                return;
            }
            var approvedSnapshot = batches.findApprovedSnapshotReview();
            if (approvedSnapshot.isPresent()) {
                ingestion.resumeApprovedSnapshot(approvedSnapshot.get().getId());
                return;
            }
            var staleReconciliation = batches.findStaleReconciliation(Instant.now().minus(Duration.ofMinutes(1)));
            if (staleReconciliation.isPresent()) {
                log.warn("Resuming durable reconciliation checkpoint: batchId={} reportType={}",
                        staleReconciliation.get().getId(), staleReconciliation.get().getReportSection().getId());
                ingestion.resumeReconciliation(staleReconciliation.get().getId());
            }
        } finally {
            running.set(false);
        }
    }

}
