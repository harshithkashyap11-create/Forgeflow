package com.forgeflow.notifications;

import com.forgeflow.factorytime.FactoryTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperationNotifications {
    private final JdbcTemplate jdbc;
    private final FactoryTime time;

    public OperationNotifications(JdbcTemplate jdbc, FactoryTime time) {
        this.jdbc=jdbc;
        this.time=time;
    }

    public void assigned(long assignmentId,long employeeId,String workOrder) {
        jdbc.update("""
            INSERT INTO notifications (recipient,event_reference,kind,subject,recorded_at)
            SELECT username,?,'ASSIGNMENT',?,? FROM employee_accounts
            WHERE enabled=1 AND employee_id=?
            ""","ASSIGNMENT:"+assignmentId,workOrder,time.now(),employeeId);
    }

    public void route(String kind,String subject,String key) {
        String department = switch (kind) {
            case "QUALITY" -> "Quality";
            case "DISPATCH" -> "Dispatch";
            case "PROCUREMENT" -> "Procurement";
            case "ORDER" -> "Sales";
            case "PRODUCTION" -> "Cutting";
            default -> throw new IllegalArgumentException("Unknown operational notification category.");
        };
        jdbc.update("""
            INSERT INTO notifications (recipient,event_reference,kind,subject,recorded_at)
            SELECT a.username,?,?,?,? FROM employee_accounts a JOIN employees e ON e.id=a.employee_id
            WHERE a.enabled=1 AND (a.factory_scope=1 OR (e.department=? AND a.role<>'EXECUTIVE'))
                AND NOT EXISTS (SELECT 1 FROM notifications n WHERE n.recipient=a.username AND n.event_reference=?)
            """,key,kind,subject,time.now(),department,key);
    }

    public List<Map<String,Object>> inbox(String user) {
        return jdbc.queryForList("""
            SELECT id,kind,subject,recorded_at,read_at FROM notifications WHERE recipient=? ORDER BY id DESC FETCH FIRST 100 ROWS ONLY
            """,user);
    }

    @Transactional
    public boolean read(String user,long id) {
        return jdbc.update("UPDATE notifications SET read_at=COALESCE(read_at,?) WHERE id=? AND recipient=?",time.now(),id,user)==1;
    }
}
