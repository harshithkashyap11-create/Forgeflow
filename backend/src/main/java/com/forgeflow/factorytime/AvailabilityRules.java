package com.forgeflow.factorytime;

import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Half-open factory availability intervals, evaluated on the instant timeline. */
public final class AvailabilityRules {
    public record Break(LocalTime start, LocalTime end) {}
    public record Shift(LocalTime start, LocalTime end, List<Break> breaks) {}
    public record Window(Instant start, Instant end) {}

    public Instant resolve(LocalDateTime local, ZoneId zone) {
        var offsets=zone.getRules().getValidOffsets(local);
        if (offsets.size()!=1) throw new IllegalArgumentException("Factory local time is ambiguous or does not exist: " + local);
        return local.toInstant(offsets.getFirst());
    }
    public boolean overlaps(Instant start,Instant end,Instant otherStart,Instant otherEnd) {
        return start.isBefore(otherEnd) && otherStart.isBefore(end);
    }
    public boolean available(Shift shift,Set<LocalDate> holidays,ZoneId zone,Instant start,Instant end) {
        if (start==null || end==null || !start.isBefore(end)) throw new IllegalArgumentException("Provide a nonempty assignment interval.");
        return windows(shift,holidays,zone,start,end).stream().anyMatch(w->!start.isBefore(w.start()) && !end.isAfter(w.end()));
    }
    public List<Window> windows(Shift shift,Set<LocalDate> holidays,ZoneId zone,Instant start,Instant end) {
        if (shift==null || shift.start()==null || shift.end()==null || shift.breaks()==null || shift.start().equals(shift.end())
            || holidays==null || zone==null || start==null || end==null || !start.isBefore(end))
            throw new IllegalArgumentException("Provide a nonempty shift and assignment interval.");
        LocalDate first=start.atZone(zone).toLocalDate().minusDays(1), last=end.minusNanos(1).atZone(zone).toLocalDate();
        if (java.time.temporal.ChronoUnit.DAYS.between(first,last)>8) return List.of();
        List<Window> result=new ArrayList<>();
        for (LocalDate date=first; !date.isAfter(last); date=date.plusDays(1)) {
            LocalDateTime shiftStart=date.atTime(shift.start());
            LocalDateTime shiftEnd=(shift.end().isAfter(shift.start())?date:date.plusDays(1)).atTime(shift.end());
            Instant from,until;
            try { from=resolve(shiftStart,zone); until=resolve(shiftEnd,zone); }
            catch (IllegalArgumentException invalid) { continue; }
            if (!from.isBefore(until) || !overlaps(from,until,start,end)) continue;
            List<Window> pieces=new ArrayList<>(List.of(new Window(from.isBefore(start)?start:from,until.isAfter(end)?end:until)));
            boolean invalid=false;
            for (var pause:shift.breaks()) {
                if (pause==null || pause.start()==null || pause.end()==null || pause.start().equals(pause.end()))
                    throw new IllegalArgumentException("Break must have distinct start and end times.");
                LocalDate day=pause.start().isBefore(shift.start())?date.plusDays(1):date;
                LocalDateTime begin=day.atTime(pause.start());
                LocalDateTime finish=(pause.end().isAfter(pause.start())?day:day.plusDays(1)).atTime(pause.end());
                if (begin.isBefore(shiftStart) || finish.isAfter(shiftEnd)) throw new IllegalArgumentException("Break must fit within its shift.");
                try { pieces=subtract(pieces,resolve(begin,zone),resolve(finish,zone)); }
                catch (IllegalArgumentException ambiguous) { invalid=true; break; }
            }
            if (invalid) continue;
            for (LocalDate holiday:holidays) {
                Instant holidayStart=holiday.atStartOfDay(zone).toInstant();
                Instant holidayEnd=holiday.plusDays(1).atStartOfDay(zone).toInstant();
                pieces=subtract(pieces,holidayStart,holidayEnd);
            }
            result.addAll(pieces);
        }
        result.sort(java.util.Comparator.comparing(Window::start));
        return List.copyOf(result);
    }
    private List<Window> subtract(List<Window> pieces,Instant from,Instant until) {
        List<Window> result=new ArrayList<>();
        for (var part:pieces) {
            if (!overlaps(part.start(),part.end(),from,until)) { result.add(part); continue; }
            if (part.start().isBefore(from)) result.add(new Window(part.start(),from));
            if (until.isBefore(part.end())) result.add(new Window(until,part.end()));
        }
        return result;
    }
}
