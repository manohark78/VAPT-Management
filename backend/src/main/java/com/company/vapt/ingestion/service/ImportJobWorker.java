package com.company.vapt.ingestion.service;

import com.company.vapt.ingestion.domain.ImportStatus;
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
    private final AtomicBoolean running = new AtomicBoolean();

    public ImportJobWorker(ImportBatchRepository batches, ReportIngestionService ingestion, ImportBatchService batchService) {
        this.batches = batches;
        this.ingestion = ingestion;
        this.batchService = batchService;
    }

    @Scheduled(fixedDelayString = "${vapt.import.worker-poll-ms:1500}")
    public void dispatchNext() {
        if (!running.compareAndSet(false, true)) return;
        try {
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
        } finally {
            running.set(false);
        }
    }

    @Scheduled(fixedDelayString = "${vapt.import.stale-check-ms:60000}")
    public void recoverStaleJobs() {
        int failed = batches.failStaleBatches(Instant.now().minus(Duration.ofMinutes(15)));
        if (failed > 0) log.warn("Marked {} stale import jobs failed; RECEIVED jobs remain queued for automatic dispatch", failed);
    }
}
