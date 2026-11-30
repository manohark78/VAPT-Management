package com.company.vapt.finding.service;

import com.company.vapt.finding.repository.ObservationTableRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.company.vapt.common.logging.SanitizedLogException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Explicit migration-only entry point. Requires both a profile and an opt-in property. */
@Component
@Profile("observation-backfill")
public class ObservationBackfillRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ObservationBackfillRunner.class);
    private final ObservationBackfillService backfill;
    private final ObservationTableRegistry tables;
    private final int chunkSize;
    private final boolean enabled;

    public ObservationBackfillRunner(ObservationBackfillService backfill, ObservationTableRegistry tables,
            @Value("${vapt.observations.backfill.chunk-size:250}") int chunkSize,
            @Value("${vapt.observations.backfill.enabled:false}") boolean enabled) {
        this.backfill = backfill;
        this.tables = tables;
        this.chunkSize = Math.max(1, Math.min(1000, chunkSize));
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) throw new IllegalStateException(
                "Observation backfill profile requires vapt.observations.backfill.enabled=true; use only on a disposable database copy");
        for (var section : tables.allTables().keySet()) {
            java.time.Instant startedAt = java.time.Instant.now();
            long startedNanos = System.nanoTime();
            log.info("operation=observation.backfill event=started status=RUNNING reportType={} targetTable={} chunkSize={} startedAt={}",
                    section, tables.dedicatedTableFor(section), chunkSize, startedAt);
            try {
                long copied = backfill.backfillSection(section, chunkSize);
                log.info("operation=observation.backfill event=completed status=SUCCESS reportType={} targetTable={} newlyCopiedRows={} startedAt={} completedAt={} durationMs={}",
                        section, tables.dedicatedTableFor(section), copied, startedAt, java.time.Instant.now(),
                        Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L));
            } catch (RuntimeException failure) {
                log.error("operation=observation.backfill event=completed status=FAILED reportType={} targetTable={} startedAt={} completedAt={} durationMs={} errorType={}",
                        section, tables.dedicatedTableFor(section), startedAt, java.time.Instant.now(),
                        Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L), failure.getClass().getSimpleName(),
                        SanitizedLogException.from(failure));
                throw failure;
            }
        }
        for (var parity : backfill.verifyParity(chunkSize)) {
            log.info("operation=observation.parity event=completed status={} reportType={} verifiedRows={} missing={} mismatched={} extra={}",
                    parity.paritySatisfied() ? "SUCCESS" : "FAILED",
                    parity.sectionId(), parity.verifiedRows(), parity.missingRows(), parity.mismatchedRows(),
                    parity.extraRows());
            if (!parity.paritySatisfied())
                throw new IllegalStateException("Observation parity failed for " + parity.sectionId());
        }
    }
}
