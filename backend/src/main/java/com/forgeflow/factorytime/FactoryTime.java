package com.forgeflow.factorytime;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FactoryTime {
    private final ZoneId zone;
    private volatile DemoClock demoClock;
    private record DemoClock(Instant anchor, long elapsedAnchor) {}

    public FactoryTime(@Value("${forgeflow.factory.zone:Asia/Kolkata}") String zone) {
        this.zone = ZoneId.of(zone);
    }

    public Timestamp now() {
        return Timestamp.valueOf(local(nowInstant()).withNano(0));
    }

    public Instant nowInstant() {
        DemoClock clock = demoClock;
        return clock == null ? Instant.now() : clock.anchor().plusNanos(System.nanoTime() - clock.elapsedAnchor());
    }

    synchronized Instant advanceDemo(Instant target) {
        Instant current = nowInstant();
        if (target.isAfter(current)) {
            demoClock = new DemoClock(target, System.nanoTime());
            return target;
        }
        return current;
    }

    public String zone() { return zone.getId(); }
    public java.time.ZoneId zoneId() { return zone; }
    public java.time.Instant instant(LocalDateTime local) { return new AvailabilityRules().resolve(local, zone); }
    public LocalDateTime local(java.time.Instant instant) { return LocalDateTime.ofInstant(instant, zone); }

    /** Legacy wall-time scheduling cannot safely order slots through a zone transition. */
    public void requireUnambiguousLegacyInterval(LocalDateTime start, LocalDateTime end) {
        var rules = zone.getRules();
        var startOffsets = rules.getValidOffsets(start);
        var endOffsets = rules.getValidOffsets(end);
        if (startOffsets.size() != 1 || endOffsets.size() != 1)
            throw new IllegalArgumentException("Assignment intersects an ambiguous or missing time-zone transition; choose an unambiguous slot.");
        var from = start.toInstant(startOffsets.getFirst());
        var until = end.toInstant(endOffsets.getFirst());
        var transition = rules.nextTransition(from);
        if (!from.isBefore(until) || (transition != null && transition.getInstant().isBefore(until)))
            throw new IllegalArgumentException("Assignment crosses a time-zone transition; choose a slot on one side of it.");
    }
}
