package com.company.vapt.ingestion;

import com.company.vapt.ingestion.service.ImportConcurrencyLimiter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ImportConcurrencyLimiterTest {
    @Test
    void rejectsWorkWhenConfiguredImportCapacityIsFullAndAllowsRetryAfterRelease() {
        ImportConcurrencyLimiter limiter = new ImportConcurrencyLimiter(1);

        assertThat(limiter.capacity()).isEqualTo(1);
        assertThat(limiter.tryAcquire()).isTrue();
        assertThat(limiter.tryAcquire()).isFalse();
        limiter.release();
        assertThat(limiter.tryAcquire()).isTrue();
        limiter.release();
    }

    @Test
    void clampsExtremeCapacityValuesToSafeBounds() {
        assertThat(new ImportConcurrencyLimiter(0).capacity()).isEqualTo(1);
        assertThat(new ImportConcurrencyLimiter(100).capacity()).isEqualTo(16);
    }
}
