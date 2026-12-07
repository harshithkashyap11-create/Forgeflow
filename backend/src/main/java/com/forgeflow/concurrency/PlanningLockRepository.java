package com.forgeflow.concurrency;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PlanningLockRepository {
  private final JdbcTemplate jdbc;

  public PlanningLockRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public void lockFactory() {
    jdbc.queryForObject(
        "SELECT planning_version FROM factory_planning_state WHERE factory_id = 1 FOR UPDATE",
        Long.class);
  }

  public long version() {
    return jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id = 1", Long.class);
  }

  public void incrementVersion() {
    jdbc.update(
        "UPDATE factory_planning_state SET planning_version = planning_version + 1 WHERE factory_id"
            + " = 1");
  }
}
