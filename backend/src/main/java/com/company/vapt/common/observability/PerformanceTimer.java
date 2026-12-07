package com.company.vapt.common.observability;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Callable;
import org.slf4j.MDC;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.common.logging.SanitizedLogException;

@Component
public class PerformanceTimer {

    private static final Logger log = LoggerFactory.getLogger(PerformanceTimer.class);

    private final MeterRegistry meterRegistry;

    public PerformanceTimer(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    public <T> T record(String metricName, String stage, String result, Callable<T> callable) throws Exception {
        Instant startedAt = Instant.now();
        long startedNanos = System.nanoTime();
        try {
            T output = callable.call();
            Instant completedAt = Instant.now();
            Duration duration = Duration.ofNanos(Math.max(0, System.nanoTime() - startedNanos));
            recordMetric(metricName, stage, result, duration);
            logEvent(metricName, stage, result, startedAt, completedAt, duration);
            return output;
        } catch (Exception e) {
            Instant completedAt = Instant.now();
            Duration duration = Duration.ofNanos(Math.max(0, System.nanoTime() - startedNanos));
            recordMetric(metricName, stage, "ERROR", duration);
            log.error("operation={} event=completed status=FAILED stage={} startedAt={} completedAt={} durationMs={} traceId={} correlationId={} batchId={} runId={} reportType={} errorType={}",
                    safe(metricName), safe(stage), startedAt, completedAt, duration.toMillis(),
                    context(CorrelationIdFilter.TRACE_ID_MDC_KEY), context(CorrelationIdFilter.CORRELATION_ID_MDC_KEY),
                    context("batchId"), context("runId"), context("reportType"), e.getClass().getSimpleName(),
                    SanitizedLogException.from(e));
            throw e;
        }
    }

    public void recordDuration(String metricName, String stage, String result, Duration duration) {
        Duration safeDuration = duration == null || duration.isNegative() ? Duration.ZERO : duration;
        Instant completedAt = Instant.now();
        Instant startedAt = completedAt.minus(safeDuration);
        String status = result == null ? "SUCCESS" : result;
        recordMetric(metricName, stage, status, safeDuration);
        logEvent(metricName, stage, status, startedAt, completedAt, safeDuration);
    }

    private void logEvent(String operation, String stage, String status, Instant startedAt,
                          Instant completedAt, Duration duration) {
        log.info("operation={} event=completed status={} stage={} startedAt={} completedAt={} durationMs={} traceId={} correlationId={} batchId={} runId={} reportType={}",
                safe(operation), safe(status), safe(stage), startedAt, completedAt, duration.toMillis(),
                context(CorrelationIdFilter.TRACE_ID_MDC_KEY), context(CorrelationIdFilter.CORRELATION_ID_MDC_KEY),
                context("batchId"), context("runId"), context("reportType"));
    }

    private String context(String key) {
        String value = MDC.get(key);
        return value == null || value.isBlank() ? "NONE" : safe(value);
    }

    private String safe(String value) {
        if (value == null || value.isBlank()) return "default";
        String sanitized = value.replaceAll("[^A-Za-z0-9._:-]", "_");
        return sanitized.substring(0, Math.min(sanitized.length(), 128));
    }

    private void recordMetric(String metricName, String stage, String result, Duration duration) {
        Timer.builder(metricName)
                .tag("stage", stage != null ? stage : "default")
                .tag("result", result != null ? result : "SUCCESS")
                .register(meterRegistry)
                .record(duration);
    }
}

