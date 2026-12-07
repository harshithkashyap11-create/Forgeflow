package com.forgeflow.factorytime;

import com.forgeflow.concurrency.PlanningLockRepository;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolves legacy wall times atomically; never guesses offsets for ambiguous endpoints. */
@Service
public class AssignmentInstantMigration {
    private final JdbcTemplate jdbc;
    private final PlanningLockRepository lock;
    private final FactoryTime time;
    private final AvailabilityRules rules = new AvailabilityRules();
    public AssignmentInstantMigration(JdbcTemplate jdbc, PlanningLockRepository lock, FactoryTime time) {
        this.jdbc=jdbc; this.lock=lock; this.time=time;
    }
    private record Row(long id, LocalDateTime start, LocalDateTime end, long startEpoch, long endEpoch) {}
    @Transactional
    public void migrate() {
        long version=lock.version();
        ZoneId zone=ZoneId.of(time.zone());
        var config=jdbc.queryForList("SELECT zone_id FROM factory_time_config WHERE factory_id=1",String.class);
        if (!config.isEmpty()) {
            if (!config.getFirst().equals(zone.getId())) throw new IllegalStateException("Configured factory zone differs from the migrated assignment zone.");
            if (jdbc.queryForObject("SELECT COUNT(*) FROM assignments WHERE start_epoch IS NULL OR end_epoch IS NULL",Integer.class)>0)
                throw new IllegalStateException("Assignments without instants require operator review.");
            return;
        }
        List<Row> rows=jdbc.query("SELECT id,scheduled_start,scheduled_end FROM assignments ORDER BY id",(r,n)-> {
            LocalDateTime start=r.getObject(2,LocalDateTime.class), end=r.getObject(3,LocalDateTime.class);
            try {
                long from=rules.resolve(start,zone).getEpochSecond(), until=rules.resolve(end,zone).getEpochSecond();
                if (start.getNano()!=0 || end.getNano()!=0 || from>=until) throw new IllegalStateException("invalid or non-second interval");
                return new Row(r.getLong(1),start,end,from,until);
            } catch (IllegalArgumentException | IllegalStateException bad) {
                throw new IllegalStateException("Assignment " + r.getLong(1) + " has ambiguous, invalid or non-second legacy times; review before migration.",bad);
            }
        });
        lock.lockFactory();
        if (lock.version()!=version || jdbc.queryForObject("SELECT COUNT(*) FROM factory_time_config",Integer.class)!=0
            || jdbc.queryForObject("SELECT COUNT(*) FROM assignments",Integer.class)!=rows.size())
            throw new IllegalStateException("Planning data changed during timestamp migration; retry with writers stopped.");
        jdbc.query("SELECT assignment_id,active_since FROM production_runs WHERE active_since IS NOT NULL", r -> {
            LocalDateTime activeSince = r.getObject("active_since", LocalDateTime.class);
            try {
                rules.resolve(activeSince, zone);
            } catch (IllegalArgumentException bad) {
                throw new IllegalStateException("Production clock for assignment " + r.getLong("assignment_id")
                    + " has an ambiguous or invalid legacy time; review before migration.", bad);
            }
        });
        for (var row:rows) {
            int changed=jdbc.update("UPDATE assignments SET start_epoch=?,end_epoch=? WHERE id=? AND scheduled_start=? AND scheduled_end=? AND start_epoch IS NULL AND end_epoch IS NULL",
                row.startEpoch(),row.endEpoch(),row.id(),row.start(),row.end());
            if (changed!=1) throw new IllegalStateException("Assignment changed during timestamp migration; retry with writers stopped.");
        }
        jdbc.update("INSERT INTO factory_time_config(factory_id,zone_id) VALUES (1,?)",zone.getId());
        lock.incrementVersion();
    }
}
