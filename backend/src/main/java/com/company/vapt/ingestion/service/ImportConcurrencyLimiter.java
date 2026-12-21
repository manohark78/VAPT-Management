package com.company.vapt.ingestion.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;

/** Bounds simultaneous CPU/memory-heavy parsing and enrichment pipelines per application instance. */
@Component
public class ImportConcurrencyLimiter {
    private final Semaphore permits;
    private final int capacity;
    private final AtomicReference<String> activeReportName = new AtomicReference<>();

    public ImportConcurrencyLimiter(@Value("${vapt.ingestion.max-concurrent:1}") int configuredCapacity) {
        capacity = Math.max(1, Math.min(16, configuredCapacity));
        permits = new Semaphore(capacity, true);
    }

    public boolean tryAcquire() { return tryAcquire("Another report"); }
    public boolean tryAcquire(String reportName) {
        if (!permits.tryAcquire()) return false;
        activeReportName.set(reportName);
        return true;
    }
    public String activeReportName() { return activeReportName.get(); }
    public void release() {
        activeReportName.set(null);
        permits.release();
    }
    public int capacity() { return capacity; }
}





