package com.forgeflow.factorytime;

import com.forgeflow.concurrency.PlanningLockRepository;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolves legacy wall times atomically without guessing offsets. */
@Service
public class AssignmentInstantMigration {
    private final JdbcTemplate jdbc;
    private final PlanningLockRepository lock;
    private final FactoryTime time;
    private final AvailabilityRules rules = new AvailabilityRules();

    public AssignmentInstantMigration(JdbcTemplate jdbc, PlanningLockRepository lock, FactoryTime time) {
        this.jdbc = jdbc;
        this.lock = lock;
        this.time = time;
    }

    private record AssignmentTimes(long id, long start, long end) {}
    private record ActiveClock(long assignmentId, long start) {}

    @Transactional
    public void migrate() {
        lock.lockFactory();
        ZoneId zone = time.zoneId();
        var config = jdbc.queryForList("SELECT zone_id FROM factory_time_config WHERE factory_id=1", String.class);
        if (config.isEmpty()) {
            migrateAssignments(zone);
        } else {
            if (!config.getFirst().equals(zone.getId()))
                throw new IllegalStateException("Configured factory zone differs from the migrated assignment zone.");
            if (jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE start_epoch IS NULL OR end_epoch IS NULL", Integer.class) > 0)
                throw new IllegalStateException("Assignments without instants require operator review.");
        }
        var clocks = jdbc.query("""
            SELECT assignment_id, active_since FROM production_runs
            WHERE active_since IS NOT NULL ORDER BY assignment_id
            """, (row, index) -> {
            long id = row.getLong(1);
            long start = resolve(row.getObject(2, LocalDateTime.class), zone, "Production clock for assignment " + id);
            return new ActiveClock(id, start);
        });
        for (var clock : clocks) {
            jdbc.update("UPDATE production_runs SET active_epoch=?, active_since=NULL WHERE assignment_id=?",
                clock.start(), clock.assignmentId());
        }
        if (config.isEmpty() || !clocks.isEmpty()) lock.incrementVersion();
    }

    private void migrateAssignments(ZoneId zone) {
        var assignments = jdbc.query("""
            SELECT id, scheduled_start, scheduled_end FROM assignments ORDER BY id
            """, (row, index) -> {
            long id = row.getLong(1);
            long start = resolve(row.getObject(2, LocalDateTime.class), zone, "Assignment " + id);
            long end = resolve(row.getObject(3, LocalDateTime.class), zone, "Assignment " + id);
            if (start >= end) throw new IllegalStateException("Assignment " + id + " has an invalid legacy interval; review before migration.");
            return new AssignmentTimes(id, start, end);
        });
        for (var assignment : assignments) {
            int changed = jdbc.update("""
                UPDATE assignments SET start_epoch=?, end_epoch=? WHERE id=? AND start_epoch IS NULL AND end_epoch IS NULL
                """, assignment.start(), assignment.end(), assignment.id());
            if (changed != 1) throw new IllegalStateException("Assignment already has derived times; review before migration.");
        }
        jdbc.update("INSERT INTO factory_time_config(factory_id,zone_id) VALUES (1,?)", zone.getId());
    }

    private long resolve(LocalDateTime value, ZoneId zone, String record) {
        try {
            if (value.getNano() != 0) throw new IllegalArgumentException("Subsecond legacy time.");
            return rules.resolve(value, zone).getEpochSecond();
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException(record + " has an ambiguous, invalid or non-second legacy time; review before migration.", invalid);
        }
    }
}
