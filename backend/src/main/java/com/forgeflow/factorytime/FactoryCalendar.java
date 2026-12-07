package com.forgeflow.factorytime;

import java.time.*;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class FactoryCalendar {
    private final JdbcTemplate jdbc;
    private final FactoryTime time;
    private final AvailabilityRules rules = new AvailabilityRules();
    public FactoryCalendar(JdbcTemplate jdbc, FactoryTime time) { this.jdbc=jdbc; this.time=time; }
    public List<AvailabilityRules.Break> breaks(String start,String end) {
        return jdbc.query("SELECT break_start,break_end FROM factory_shift_breaks WHERE shift_start=? AND shift_end=? ORDER BY break_start",
            (r,n)->new AvailabilityRules.Break(LocalTime.parse(r.getString(1)),LocalTime.parse(r.getString(2))),start,end);
    }
    public Set<LocalDate> holidays() {
        return jdbc.query("SELECT holiday_date FROM factory_holidays",(r,n)->r.getDate(1).toLocalDate()).stream().collect(Collectors.toUnmodifiableSet());
    }
    public boolean available(String start,String end,Instant from,Instant until) {
        return rules.available(new AvailabilityRules.Shift(LocalTime.parse(start),LocalTime.parse(end),breaks(start,end)),holidays(),time.zoneId(),from,until);
    }
}
