package com.forgeflow.assignments;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @ActiveProfiles("test") @DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AssignmentCalendarIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired AssignmentService service;
    private AssignmentRequest request(String code, String a,String b) {
        return new AssignmentRequest(code,2L,2L,LocalDateTime.parse(a),LocalDateTime.parse(b));
    }
    @Test void overnightShiftRespectsBreakHolidayAndCrossMidnightConflicts() {
        jdbc.update("UPDATE employees SET shift_start='22:00',shift_end='06:00' WHERE id=2");
        jdbc.update("INSERT INTO factory_shift_breaks (shift_start,shift_end,break_start,break_end) VALUES ('22:00','06:00','02:00','02:30')");
        jdbc.update("INSERT INTO factory_holidays (holiday_date,description) VALUES (DATE '2027-01-15','Holiday')");
        service.create(request("CUT-1048","2027-01-12T23:30:00","2027-01-13T01:00:00"),"test");
        assertThatThrownBy(()->service.check(request("CUT-1049","2027-01-13T00:30:00","2027-01-13T01:30:00"))).isInstanceOf(AssignmentConflictException.class);
        assertThatThrownBy(()->service.check(request("CUT-1049","2027-01-13T01:45:00","2027-01-13T02:15:00"))).isInstanceOf(AssignmentConflictException.class);
        assertThatThrownBy(()->service.check(request("CUT-1049","2027-01-14T23:30:00","2027-01-15T00:30:00"))).isInstanceOf(AssignmentConflictException.class);
        service.check(request("CUT-1049","2027-01-13T02:30:00","2027-01-13T03:30:00"));
    }
}
