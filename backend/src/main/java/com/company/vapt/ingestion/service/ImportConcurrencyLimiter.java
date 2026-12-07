package com.company.vapt.ingestion.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;

/** Bounds simultaneous CPU/memory-heavy parsing and enrichment pipelines per application instance. */
@Component
public class ImportConcurrencyLimiter {
    private final Semaphore permits;
    private final int capacity;

    public ImportConcurrencyLimiter(@Value("${vapt.ingestion.max-concurrent:2}") int configuredCapacity) {
        capacity = Math.max(1, Math.min(16, configuredCapacity));
        permits = new Semaphore(capacity, true);
    }

    public boolean tryAcquire() { return permits.tryAcquire(); }
    public void release() { permits.release(); }
    public int capacity() { return capacity; }
}





