package com.forgeflow.assignments;

import java.time.LocalDateTime;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties="forgeflow.factory.zone=America/New_York")
@ActiveProfiles("test")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AssignmentInstantIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired AssignmentService service;
    @Test void storesInstantsAndAllowsShiftAcrossFallTransition() {
        jdbc.update("UPDATE employees SET shift_start='00:00', shift_end='04:00' WHERE id=2");
        var start=LocalDateTime.parse("2024-11-03T00:30:00");
        var end=LocalDateTime.parse("2024-11-03T02:30:00");
        var result=service.create(new AssignmentRequest("CUT-1048",2L,2L,start,end),"test");
        assertThat(jdbc.queryForObject("SELECT start_epoch FROM assignments WHERE id=?",Long.class,result.id())).isEqualTo(Instant.parse("2024-11-03T04:30:00Z").getEpochSecond());
        assertThat(jdbc.queryForObject("SELECT end_epoch FROM assignments WHERE id=?",Long.class,result.id())).isEqualTo(Instant.parse("2024-11-03T07:30:00Z").getEpochSecond());
        assertThatThrownBy(() -> service.check(new AssignmentRequest("CUT-1049",2L,2L,LocalDateTime.parse("2024-11-03T02:00:00"),LocalDateTime.parse("2024-11-03T03:00:00"))))
            .isInstanceOf(AssignmentConflictException.class);
    }
}
