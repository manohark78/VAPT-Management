package com.company.vapt.common.time;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;

class TimezoneUtilsTest {
    @Test
    void formatsUtcMidnightAtFixedIstOffset() {
        assertThat(TimezoneUtils.convertUtcToIst(Instant.parse("2024-01-15T00:00:00Z")))
                .isEqualTo("2024-01-15 05:30 IST");
        assertThat(TimezoneUtils.formatApplicationTimestamp(Instant.parse("2024-07-15T00:00:00Z")))
                .isEqualTo("2024-07-15 05:30 IST");
    }

    @Test
    void returnsNullForMissingTimestamps() {
        assertThat(TimezoneUtils.convertUtcToIst(null)).isNull();
    }
}
