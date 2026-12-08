package com.forgeflow.factory;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class FulfilmentStatusTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test void repeatedReworkRemainsOpenUntilFinalDisposition() throws Exception {
        long order = fixture(3);
        check(order).andExpect(jsonPath("$.qualityState").value("AWAITING_INITIAL_INSPECTION"));
        inspect(order, "INITIAL", 1, 0, 1).andExpect(jsonPath("$.qualityState").value("AWAITING_INITIAL_INSPECTION"))
            .andExpect(jsonPath("$.availableToShip").value(1));
        inspect(order, "INITIAL", 0, 0, 1).andExpect(jsonPath("$.qualityState").value("REWORK_PENDING"));
        assertThat(jdbc.queryForObject("SELECT status FROM factory_orders WHERE id=?", String.class, order)).isEqualTo("PRODUCED");

        // Older revisions stored REJECTED even with outstanding rework.
        jdbc.update("UPDATE factory_orders SET status='REJECTED' WHERE id=?", order);
        mvc.perform(get("/api/v1/factory").with(httpBasic("dispatch", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.orders[0].qualityState").value("REWORK_PENDING"));

        send("dispatch", order, "/shipments", Map.of("reference", "OVER", "quantity", 2)).andExpect(status().isConflict());
        rework(order, 2).andExpect(jsonPath("$.qualityState").value("READY_FOR_REINSPECTION"));
        inspect(order, "REWORK", 0, 1, 1).andExpect(jsonPath("$.qualityState").value("REWORK_PENDING"))
            .andExpect(jsonPath("$.rejected").value(1));
        rework(order, 1).andExpect(jsonPath("$.qualityState").value("READY_FOR_REINSPECTION"));
        inspect(order, "REWORK", 1, 0, 0).andExpect(jsonPath("$.qualityState").value("PARTIALLY_ACCEPTED_FINAL"))
            .andExpect(jsonPath("$.availableToShip").value(2)).andExpect(jsonPath("$.rejected").value(1));
        send("dispatch", order, "/shipments", Map.of("reference", "ALL", "quantity", 3)).andExpect(status().isConflict());
        send("dispatch", order, "/shipments", Map.of("reference", "PASSED", "quantity", 2)).andExpect(status().isCreated());
    }

    @Test void distinguishesFullAcceptanceFromFinalRejection() throws Exception {
        long order = fixture(1);
        inspect(order, "INITIAL", 0, 0, 1).andExpect(jsonPath("$.qualityState").value("REWORK_PENDING"));
        rework(order, 1).andExpect(jsonPath("$.qualityState").value("READY_FOR_REINSPECTION"));
        inspect(order, "REWORK", 1, 0, 0).andExpect(jsonPath("$.qualityState").value("ACCEPTED"));
        long rejectedOrder = order + 1;
        jdbc.update("""
            INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status)
            VALUES (?,'Rejected fixture','MAT',500,1,'PRODUCED')
            """, rejectedOrder);
        inspect(rejectedOrder, "INITIAL", 0, 1, 0).andExpect(jsonPath("$.qualityState").value("FINALLY_REJECTED"))
            .andExpect(jsonPath("$.availableToShip").value(0));
        send("dispatch", rejectedOrder, "/shipments", Map.of("reference", "REJECTED", "quantity", 1)).andExpect(status().isConflict());
    }

    @Test void legacyInspectionWithoutDispositionColumnsRemainsFinal() throws Exception {
        long order = fixture(2);
        jdbc.update("""
            INSERT INTO quality_inspections (order_id,accepted_quantity,notes,inspector,recorded_at)
            VALUES (?,1,'Original quality result','supervisor',CURRENT_TIMESTAMP)
            """, order);
        check(order).andExpect(jsonPath("$.qualityState").value("PARTIALLY_ACCEPTED_FINAL"))
            .andExpect(jsonPath("$.uninspected").value(0)).andExpect(jsonPath("$.rejected").value(1));
    }

    private long fixture(int quantity) {
        jdbc.update("INSERT INTO inspection_criteria (id,label,instruction) VALUES (89,'Fixture','Check dimensions')");
        jdbc.update("""
            INSERT INTO factory_orders (id,customer,material,length_mm,quantity,status)
            VALUES (89,'Quality fixture','MAT',500,?,'PRODUCED')
            """, quantity);
        return 89;
    }

    private ResultActions check(long order) throws Exception {
        return mvc.perform(get("/api/v1/factory/orders/" + order + "/fulfilment").with(httpBasic("dispatch", "forgeflow-demo")))
            .andExpect(status().isOk());
    }

    private ResultActions inspect(long order, String kind, int accepted, int rejected, int rework) throws Exception {
        return send("supervisor", order, "/quality", Map.of("criteriaId", 89, "kind", kind,
            "accepted", accepted, "rejected", rejected, "rework", rework, "defect", "Fit", "notes", "Measured"))
            .andExpect(status().isOk());
    }

    private ResultActions rework(long order, int units) throws Exception {
        return send("supervisor", order, "/rework", Map.of("quantity", units, "reason", "Adjusted fit"))
            .andExpect(status().isOk());
    }

    private ResultActions send(String user, long order, String path, Object body) throws Exception {
        return mvc.perform(post("/api/v1/factory/orders/" + order + path).with(httpBasic(user, "forgeflow-demo"))
            .with(csrf()).contentType("application/json").content(json.writeValueAsBytes(body)));
    }
}
