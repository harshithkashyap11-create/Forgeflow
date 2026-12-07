package com.forgeflow.factorytime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class LegacyTimestampCheckTest {
    @Test
    void classifiesNormalGapAndOverlapWithoutGuessingAnOffset() {
        var zone = ZoneId.of("America/New_York");
        assertThat(LegacyTimestampCheck.classify(LocalDateTime.parse("2024-01-15T12:00:00"), zone))
            .isEqualTo("UNIQUE");
        assertThat(LegacyTimestampCheck.classify(LocalDateTime.parse("2024-03-10T02:30:00"), zone))
            .isEqualTo("GAP");
        assertThat(LegacyTimestampCheck.classify(LocalDateTime.parse("2024-11-03T01:30:00"), zone))
            .isEqualTo("OVERLAP");
    }
}
