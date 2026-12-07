package com.forgeflow.factorytime;

import java.time.*;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class AvailabilityRulesTest {
    private final ZoneId zone = ZoneId.of("America/New_York");
    private final AvailabilityRules rules = new AvailabilityRules();
    @Test void overnightShiftAllowsMidnightAndRejectsOverlappingBreak() {
        var shift = new AvailabilityRules.Shift(LocalTime.of(22,0), LocalTime.of(6,0),
            List.of(new AvailabilityRules.Break(LocalTime.of(2,0),LocalTime.of(2,30))));
        assertThat(rules.available(shift, Set.of(), zone, Instant.parse("2027-01-13T04:00:00Z"), Instant.parse("2027-01-13T06:00:00Z"))).isTrue();
        assertThat(rules.available(shift, Set.of(), zone, Instant.parse("2027-01-13T06:45:00Z"), Instant.parse("2027-01-13T07:15:00Z"))).isFalse();
        assertThat(rules.available(shift, Set.of(), zone, Instant.parse("2027-01-13T07:30:00Z"), Instant.parse("2027-01-13T08:00:00Z"))).isTrue();
    }
    @Test void holidayBlocksOnlyThePartFallingOnThatFactoryDate() {
        var shift = new AvailabilityRules.Shift(LocalTime.of(22,0), LocalTime.of(6,0), List.of());
        var holiday = Set.of(LocalDate.of(2027,1,13));
        assertThat(rules.available(shift, holiday, zone, Instant.parse("2027-01-13T04:00:00Z"), Instant.parse("2027-01-13T05:00:00Z"))).isTrue();
        assertThat(rules.available(shift, holiday, zone, Instant.parse("2027-01-13T04:00:00Z"), Instant.parse("2027-01-13T06:00:00Z"))).isFalse();
    }
    @Test void rejectsAmbiguousAndMissingWallTimesInsteadOfChoosingOffsets() {
        assertThatThrownBy(() -> rules.resolve(LocalDateTime.parse("2024-03-10T02:30:00"), zone)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.resolve(LocalDateTime.parse("2024-11-03T01:30:00"), zone)).isInstanceOf(IllegalArgumentException.class);
        assertThat(rules.resolve(LocalDateTime.parse("2024-01-15T12:00:00"), zone)).isEqualTo(Instant.parse("2024-01-15T17:00:00Z"));
    }
    @Test void instantOverlapDetectsBothRepeatedHours() {
        assertThat(rules.overlaps(Instant.parse("2024-11-03T05:30:00Z"), Instant.parse("2024-11-03T06:30:00Z"),
            Instant.parse("2024-11-03T06:00:00Z"), Instant.parse("2024-11-03T07:00:00Z"))).isTrue();
        assertThat(rules.overlaps(Instant.parse("2024-11-03T05:30:00Z"), Instant.parse("2024-11-03T06:00:00Z"),
            Instant.parse("2024-11-03T06:00:00Z"), Instant.parse("2024-11-03T07:00:00Z"))).isFalse();
    }
    @Test void multiDayIntervalCannotFitOneShift() {
        var shift = new AvailabilityRules.Shift(LocalTime.of(22,0), LocalTime.of(6,0), List.of());
        assertThat(rules.available(shift, Set.of(), zone, Instant.parse("2027-01-13T04:00:00Z"), Instant.parse("2037-01-13T06:00:00Z"))).isFalse();
    }

    @Test void shiftAcrossFallBackIncludesBothOccurrencesAsDistinctInstants() {
        var shift = new AvailabilityRules.Shift(LocalTime.MIDNIGHT, LocalTime.of(3,0), List.of());
        assertThat(rules.available(shift, Set.of(), zone, Instant.parse("2024-11-03T05:15:00Z"), Instant.parse("2024-11-03T05:45:00Z"))).isTrue();
        assertThat(rules.available(shift, Set.of(), zone, Instant.parse("2024-11-03T06:15:00Z"), Instant.parse("2024-11-03T06:45:00Z"))).isTrue();
    }
    @Test void shiftWithAmbiguousBoundaryIsNotAvailable() {
        var shift = new AvailabilityRules.Shift(LocalTime.of(1,30), LocalTime.of(3,0), List.of());
        assertThat(rules.available(shift, Set.of(), zone, Instant.parse("2024-11-03T06:30:00Z"), Instant.parse("2024-11-03T07:00:00Z"))).isFalse();
    }

}
