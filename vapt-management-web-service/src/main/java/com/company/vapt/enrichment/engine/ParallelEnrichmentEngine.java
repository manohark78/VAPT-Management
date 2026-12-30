package com.company.vapt.enrichment.engine;

import com.company.vapt.common.database.DatabaseCapabilities;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Universal parallel processing engine for enrichment chunks across all 6 report types.
 * Uses PostgreSQL-tuned thread counts and preserves
 * deterministic chunk ordering.
 */
@Component
public class ParallelEnrichmentEngine {

    private static final Logger log = LoggerFactory.getLogger(ParallelEnrichmentEngine.class);
    private final DatabaseCapabilities dbCapabilities;
    private final ExecutorService executor;

    public ParallelEnrichmentEngine(DatabaseCapabilities dbCapabilities) {
        this.dbCapabilities = dbCapabilities;
        AtomicInteger threadCounter = new AtomicInteger(1);
        this.executor = Executors.newFixedThreadPool(dbCapabilities.getOptimalEnrichmentThreads(), work -> {
            Thread thread = new Thread(work, "vapt-enrich-" + threadCounter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Processes a list of items in parallel chunks using database-adaptive thread counts
     * and returns the chunk outputs in original chunk order.
     */
    public <T, R> List<R> processInParallel(
            String reportType,
            List<T> items,
            Function<List<T>, R> chunkProcessor) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        int chunkSize = dbCapabilities.getOptimalChunkSize();
        List<List<T>> chunks = partition(items, chunkSize);
        int threads = Math.min(dbCapabilities.getOptimalEnrichmentThreads(), chunks.size());

        long started = System.nanoTime();
        if (threads <= 1 || chunks.size() == 1) {
            List<R> results = new ArrayList<>(chunks.size());
            for (List<T> chunk : chunks) {
                results.add(chunkProcessor.apply(chunk));
            }
            long ms = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
            log.info("Parallel enrichment: {} threads, {} chunks (reportType={}, totalRows={}, durationMs={})",
                    1, chunks.size(), reportType, items.size(), ms);
            return results;
        }

        List<Future<R>> futures = new ArrayList<>(chunks.size());
        try {
            for (List<T> chunk : chunks) {
                futures.add(executor.submit(() -> chunkProcessor.apply(chunk)));
            }
            List<R> results = new ArrayList<>(chunks.size());
            for (Future<R> future : futures) {
                results.add(future.get());
            }
            long ms = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
            log.info("Parallel enrichment: {} threads, {} chunks (reportType={}, totalRows={}, durationMs={})",
                    threads, chunks.size(), reportType, items.size(), ms);
            return results;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Parallel enrichment interrupted for " + reportType, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RuntimeException re) throw re;
            throw new IllegalStateException("Parallel enrichment failed for " + reportType, cause);
        } finally {
            futures.forEach(future -> future.cancel(true));
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private static <T> List<List<T>> partition(List<T> items, int chunkSize) {
        List<List<T>> chunks = new ArrayList<>((items.size() + chunkSize - 1) / chunkSize);
        for (int i = 0; i < items.size(); i += chunkSize) {
            chunks.add(items.subList(i, Math.min(i + chunkSize, items.size())));
        }
        return chunks;
    }
}
