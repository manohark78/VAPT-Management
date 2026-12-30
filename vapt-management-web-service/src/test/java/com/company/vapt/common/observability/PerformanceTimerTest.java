package com.company.vapt.common.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.IOException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class PerformanceTimerTest {
    @Test
    void recordsMonotonicNonnegativeDurationAndSafeCorrelationContext() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        PerformanceTimer timer = new PerformanceTimer(registry);
        Logger logger = (Logger) LoggerFactory.getLogger(PerformanceTimer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        MDC.put("traceId", "trace-123");
        MDC.put("correlationId", "corr-456");
        try {
            assertEquals("ok", timer.record("test.pipeline", "PARSING", "SUCCESS", () -> "ok"));
            assertThrows(IOException.class, () -> timer.record("test.pipeline", "PARSING", "SUCCESS",
                    () -> { throw new IOException("secret uploaded row content"); }));
            timer.recordDuration("test.pipeline", "PARSING", "SUCCESS", Duration.ofMillis(1));

            assertTrue(registry.get("test.pipeline").tag("stage", "PARSING").timers().stream()
                    .mapToLong(io.micrometer.core.instrument.Timer::count).sum() >= 3);
            assertTrue(appender.list.stream().anyMatch(event -> event.getFormattedMessage().contains("traceId=trace-123")
                    && event.getFormattedMessage().contains("correlationId=corr-456")
                    && event.getFormattedMessage().contains("startedAt=")
                    && event.getFormattedMessage().contains("completedAt=")
                    && event.getFormattedMessage().matches(".*durationMs=\\d+.*")));
            ILoggingEvent failure = appender.list.stream().filter(event -> event.getFormattedMessage().contains("errorType=IOException"))
                    .findFirst().orElseThrow();
            assertFalse(failure.getFormattedMessage().contains("secret uploaded row content"));
            assertFalse(failure.getThrowableProxy().getMessage().contains("secret uploaded row content"));
            assertTrue(failure.getThrowableProxy().getStackTraceElementProxyArray().length > 0);
        } finally {
            MDC.clear();
            logger.detachAppender(appender);
            registry.close();
        }
    }
}
