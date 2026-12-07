package com.forgeflow.assignments;

import java.time.LocalDateTime;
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
class AssignmentTimeZoneSafetyTest {
    @Autowired AssignmentService service;
    @Autowired JdbcTemplate jdbc;
    @Test void rejectsAmbiguousMissingAndTransitionCrossingSlotsWithoutGuessing() {
        jdbc.update("UPDATE employees SET shift_start='00:00', shift_end='04:00' WHERE id=2");
        for (String[] interval : new String[][] {
                {"2024-03-10T02:15:00","2024-03-10T03:15:00"},
                {"2024-11-03T01:15:00","2024-11-03T02:15:00"}}) {
            var request = new AssignmentRequest("CUT-1048",2L,2L,LocalDateTime.parse(interval[0]),LocalDateTime.parse(interval[1]));
            assertThatThrownBy(() -> service.check(request)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ambiguous or does not exist");
        }
        service.check(new AssignmentRequest("CUT-1048",2L,2L,LocalDateTime.parse("2024-01-15T01:00:00"),LocalDateTime.parse("2024-01-15T02:00:00")));
    }
}
