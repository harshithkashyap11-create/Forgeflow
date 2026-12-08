package com.forgeflow.factory;

import com.forgeflow.factorytime.FactoryTime;
import java.time.Instant;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProductCatalogueTest {
    @Autowired MockMvc mvc;
    @MockitoSpyBean FactoryTime time;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test void rejectsCyclicRoutesBeforeCreatingAProductRevision() throws Exception {
        publish("CYCLE", "Fictional cycle", List.of("CHECK")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/factory/products").with(httpBasic("sales", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.code == 'CYCLE')]").isEmpty());
    }

    @Test void rejectsUnsupportedCuttingPredecessorsAndMissingCutting() throws Exception {
        var component = Map.of("code", "SIDE", "material", "AL-30", "grade", "6063", "profile", "30 MM TUBE",
            "lengthMm", 900, "quantity", 1, "materialCostPerMeter", "100.00");
        jdbc.update("INSERT INTO factory_skills (code) VALUES (?)", "ROUTE-PREP");
        var prep = Map.of("code", "PREP", "skill", "ROUTE-PREP", "minutesPerUnit", 5, "dependsOn", List.of());
        var cut = Map.of("code", "CUT", "skill", "CUTTING", "minutesPerUnit", 8, "dependsOn", List.of("PREP"));
        var unknown = Map.of("code", "CUT", "skill", "CUTTING", "minutesPerUnit", 8, "dependsOn", List.of("MISSING"));
        long version = jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class);
        long audits = jdbc.queryForObject("SELECT COUNT(*) FROM factory_audit", Long.class);
        for (var route : List.of(List.of(prep, cut), List.of(prep), List.of(unknown))) {
            send("manager", "/products", Map.of("code", "UNSUPPORTED-ROUTE", "name", "Unsupported route",
                "components", List.of(component), "operations", route)).andExpect(status().isBadRequest());
        }
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM products WHERE code='UNSUPPORTED-ROUTE'", Long.class)).isZero();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT planning_version FROM factory_planning_state WHERE factory_id=1", Long.class)).isEqualTo(version);
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM factory_audit", Long.class))
            .isEqualTo(audits);
    }

    @Test void keepsPriorRevisionsAfterPublishingAnAmendment() throws Exception {
        var first = publish("FRAME", "Initial frame", List.of()).andExpect(status().isCreated())
            .andExpect(jsonPath("$.revision").value(1)).andReturn();
        long version = json.readTree(first.getResponse().getContentAsString()).get("id").asLong();
        publish("FRAME", "Revised frame", List.of()).andExpect(status().isCreated()).andExpect(jsonPath("$.revision").value(2));
        mvc.perform(get("/api/v1/factory/products/" + version).with(httpBasic("sales", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Initial frame"))
            .andExpect(jsonPath("$.components[0].quantity").value(2))
            .andExpect(jsonPath("$.operations[1].dependsOn[0]").value("CUT"));
    }

    @Test void productEnquiryKeepsItsBomAndCalculatesTheQuoteFromOrderQuantity() throws Exception {
        var result = publish("QUOTE-FRAME", "Frame quote", List.of()).andExpect(status().isCreated()).andReturn();
        long version = json.readTree(result.getResponse().getContentAsString()).get("id").asLong();
        String enquiry = json.writeValueAsString(Map.of("customer", "Fictional Works", "quantity", 2, "productRevision", version, "deliveryDate", "2036-01-19"));
        var created = mvc.perform(post("/api/v1/factory/product-enquiries").with(httpBasic("sales", "forgeflow-demo"))
            .with(csrf()).contentType("application/json").content(enquiry))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.components[0].quantity").value(4)).andReturn();
        long id = json.readTree(created.getResponse().getContentAsString()).get("id").asLong();
        publish("QUOTE-FRAME", "Later version", List.of()).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/factory/product-enquiries/" + id + "/quotes").with(httpBasic("sales", "forgeflow-demo"))
                .with(csrf()).contentType("application/json")
                .content("""
                    {"price":"5000.00","otherDirectCost":"25.00","validUntil":"2036-01-01"}
                    """))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.materialCost").value(480))
            .andExpect(jsonPath("$.labourCost").value(260)).andExpect(jsonPath("$.totalCost").value(765));
        mvc.perform(get("/api/v1/factory/product-enquiries/" + id).with(httpBasic("sales", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.productRevision").value(version))
            .andExpect(jsonPath("$.productName").value("Frame quote"));
    }

    @Test void selectionChecksStockAndRoutesAndRequiresAnAuthorizedReview() throws Exception {
        long version = id(publish("SELECTION", "Selection frame", List.of()).andExpect(status().isCreated()));
        long order = id(send("sales", "/product-enquiries", Map.of("customer", "Fictional factory", "quantity", 2,
            "productRevision", version, "deliveryDate", "2036-01-19")).andExpect(status().isCreated()));
        send("sales", "/product-enquiries/" + order + "/quotes", Map.of("price", "4000.00",
            "otherDirectCost", "25.00", "validUntil", "2036-01-10")).andExpect(status().isCreated());
        send("manager", "/product-enquiries/" + order + "/quotes/1/approve", Map.of()).andExpect(status().isOk());
        send("sales", "/product-enquiries/" + order + "/quotes/1/accept", Map.of()).andExpect(status().isOk());
        var request = Map.of("priority", List.of(order), "capacityMinutes", 120, "kerfMm", 3,
            "start", "2036-01-06T09:00:00", "end", "2036-01-06T18:00:00");
        send("manager", "/order-selection", request).andExpect(status().isCreated())
            .andExpect(jsonPath("$.assessment.feasible").value(false))
            .andExpect(jsonPath("$.assessment.candidates[0].recommendation").value("POSTPONE"));
        send("inventory", "/stock", Map.of("material", "AL-30", "origin", "SELECTION-LOT", "lengthMm", 6000, "units", 2,
            "unitCost", "600.00", "receiptReference", "SELECTION-RECEIPT", "grade", "6063", "profile", "30 MM TUBE"))
            .andExpect(status().isCreated());
        long review = id(send("manager", "/order-selection", request).andExpect(status().isCreated())
            .andExpect(jsonPath("$.assessment.feasible").value(true))
            .andExpect(jsonPath("$.assessment.schedule.length()").value(2))
            .andExpect(jsonPath("$.assessment.candidates[0].recommendation").value("ACCEPT")));
        send("sales", "/order-selection/" + review + "/approve", Map.of()).andExpect(status().isForbidden());
        send("manager", "/order-selection/" + review + "/approve", Map.of())
            .andExpect(status().isOk()).andExpect(jsonPath("$.approver").value("manager"));
        mvc.perform(get("/api/v1/factory/product-enquiries/" + order).with(httpBasic("sales", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.quotations[0].status").value("CONFIRMED"));
        var jobs = jdbc.queryForList("""
            SELECT a.id FROM assignments a JOIN routed_jobs j ON j.work_order=a.work_order
            WHERE j.order_id=? ORDER BY a.start_epoch
            """, Long.class, order);
        org.assertj.core.api.Assertions.assertThat(jobs).hasSize(2);
        setTimeToSlotStart(jobs.get(1));
        send("worker", "/jobs/" + jobs.get(1) + "/transition/start", Map.of()).andExpect(status().isConflict());
        for (int index = 0; index < jobs.size(); index++) {
            long job = jobs.get(index);
            setTimeToSlotStart(job);
            send("worker", "/jobs/" + job + "/transition/start", Map.of()).andExpect(status().isOk());
            if (index == jobs.size() - 1) {
                send("worker", "/jobs/" + job + "/transition/complete", Map.of()).andExpect(status().isConflict());
                long stock = jdbc.queryForObject("SELECT stock_id FROM routed_batch_bars WHERE batch_id=?", Long.class, review);
                var output = Map.of("orderId",order,"component","FRAME-LEG","length",1200,"quantity",4);
                send("worker", "/jobs/" + job + "/material/" + stock,
                    Map.of("reusableMm",1188,"scrapMm",0,"lossMm",12,"outputs",List.of(output))).andExpect(status().isOk());
            }
            send("worker", "/jobs/" + job + "/transition/complete", Map.of()).andExpect(status().isOk());
        }
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT status FROM factory_orders WHERE id=?", String.class, order))
            .isEqualTo("PRODUCED");
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT actual_material_cost FROM routed_batch_orders WHERE order_id=?", java.math.BigDecimal.class, order))
            .isEqualByComparingTo("481.20");
        long criterion = id(send("manager","/inspection-criteria",Map.of("label","Frame dimensions", "instruction","Check length and corners")));
        send("supervisor","/orders/"+order+"/quality",Map.of("criteriaId",criterion,"kind","INITIAL",
            "accepted",1,"rejected",0,"rework",1,"defect","Corner fit","notes","One unit needs rework"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.availableToShip").value(1));
        send("dispatch","/orders/"+order+"/shipments",Map.of("reference","PRODUCT-OVER","quantity",2))
            .andExpect(status().isConflict());
        var gate = new java.util.concurrent.CountDownLatch(1);
        long shipmentId;
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var futures = List.of("PRODUCT-ONE","PRODUCT-TWO").stream().map(reference -> workers.submit(() -> {
                gate.await();
                return send("dispatch","/orders/"+order+"/shipments",Map.of("reference",reference,"quantity",1)).andReturn();
            })).toList();
            gate.countDown();
            var results = new java.util.ArrayList<org.springframework.test.web.servlet.MvcResult>();
            for (var future : futures) results.add(future.get(20,java.util.concurrent.TimeUnit.SECONDS));
            org.assertj.core.api.Assertions.assertThat(results.stream().map(result -> result.getResponse().getStatus()))
                .containsExactlyInAnyOrder(201,409);
            var success=results.stream().filter(result -> result.getResponse().getStatus()==201).findFirst().orElseThrow();
            shipmentId=json.readTree(success.getResponse().getContentAsString()).get("shipments").get(0).get("id").asLong();
        }
        send("dispatch","/orders/"+order+"/shipments/"+shipmentId+"/ship",Map.of()).andExpect(status().isOk());
        String today=time.local(time.nowInstant()).toLocalDate().toString();
        send("dispatch","/orders/"+order+"/shipments/"+shipmentId+"/deliver",Map.of("deliveryDate",today))
            .andExpect(status().isOk()).andExpect(jsonPath("$.delivered").value(1));
        send("supervisor","/orders/"+order+"/rework",Map.of("quantity",1,"reason","Aligned corner"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.readyToReinspect").value(1));
        send("supervisor","/orders/"+order+"/quality",Map.of("criteriaId",criterion,"kind","REWORK",
            "accepted",1,"rejected",0,"rework",0,"notes","Rework passes")).andExpect(status().isOk())
            .andExpect(jsonPath("$.availableToShip").value(1));
        var billed=send("manager","/orders/"+order+"/invoices",Map.of("reference","PRODUCT-INVOICE","quantity",1))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.receivables").value(2000)).andReturn();
        long invoice=json.readTree(billed.getResponse().getContentAsString()).get("invoices").get(0).get("id").asLong();
        var payment=Map.of("reference","PRODUCT-PAYMENT","amount","750.00","date",today);
        send("manager","/orders/"+order+"/invoices/"+invoice+"/payments",payment)
            .andExpect(status().isCreated()).andExpect(jsonPath("$.receivables").value(1250));
        send("manager","/orders/"+order+"/invoices/"+invoice+"/payments",payment).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/factory/orders/"+order+"/cost").with(httpBasic("manager","forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.actualMaterialCost").value(481.20))
            .andExpect(jsonPath("$.paymentsReceived").value(750));
        mvc.perform(get("/api/v1/factory/executive").with(httpBasic("executive","forgeflow-demo"))
                .param("from",today).param("to",today))
            .andExpect(status().isOk()).andExpect(jsonPath("$.revenue").value(2000))
            .andExpect(jsonPath("$.receivables").value(1250)).andExpect(jsonPath("$.material.INPUT_MM").value(6000));

    }

    @Test void keepsLegacyRevisionAndAcceptedQuoteReadableButExplainsPlanningBlock() throws Exception {
        long revision = id(publish("LEGACY-ROUTE", "Legacy route", List.of()).andExpect(status().isCreated()));
        var enquiry = Map.of("customer", "Legacy fixture", "quantity", 1, "productRevision", revision,
            "deliveryDate", "2036-01-19");
        long order = id(send("sales", "/product-enquiries", enquiry).andExpect(status().isCreated()));
        send("sales", "/product-enquiries/" + order + "/quotes", Map.of("price", "5000.00",
            "otherDirectCost", "25.00", "validUntil", "2036-01-10")).andExpect(status().isCreated());
        send("manager", "/product-enquiries/" + order + "/quotes/1/approve", Map.of()).andExpect(status().isOk());
        send("sales", "/product-enquiries/" + order + "/quotes/1/accept", Map.of()).andExpect(status().isOk());

        jdbc.update("INSERT INTO factory_skills (code) VALUES ('LEGACY-PREP')");
        jdbc.update("UPDATE product_operations SET skill_code='LEGACY-PREP' WHERE revision_id=? AND operation_code='CUT'", revision);
        mvc.perform(get("/api/v1/factory/product-enquiries/" + order).with(httpBasic("sales", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.productRevision").value(revision))
            .andExpect(jsonPath("$.quotations[0].status").value("ACCEPTED"));
        send("sales", "/product-enquiries", enquiry).andExpect(status().isConflict());
        var request = Map.of("priority", List.of(order), "capacityMinutes", 120, "kerfMm", 3,
            "start", "2036-01-06T09:00:00", "end", "2036-01-06T18:00:00");
        send("manager", "/order-selection", request).andExpect(status().isCreated())
            .andExpect(jsonPath("$.assessment.feasible").value(false))
            .andExpect(jsonPath("$.assessment.schedule").isEmpty())
            .andExpect(jsonPath("$.assessment.issues", org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("cannot depend on CUT"))));
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT status FROM product_quotations WHERE order_id=? AND quote_version=1", String.class, order))
            .isEqualTo("ACCEPTED");
    }

    @Test void fallsBackToAVerifiedOrderSetAndMarksTheReviewStale() throws Exception {
        long impossible = acceptedCandidate("ALT-MISSING", "UNAVAILABLE-ALT-MAT", "9000.00");
        long possible = acceptedCandidate("ALT-READY", "AVAILABLE-ALT-MAT", "3000.00");
        send("inventory", "/stock", Map.of("material", "AVAILABLE-ALT-MAT", "origin", "ALT-LOT", "lengthMm", 1000,
            "units", 1, "unitCost", "100.00", "receiptReference", "ALT-RECEIPT", "grade", "6063", "profile", "30 MM TUBE"))
            .andExpect(status().isCreated());
        var request = Map.of("priority", List.of(impossible, possible), "capacityMinutes", 8, "kerfMm", 3,
            "start", "2036-01-08T09:00:00", "end", "2036-01-08T18:00:00");
        long review = id(send("manager", "/order-selection", request).andExpect(status().isCreated())
            .andExpect(jsonPath("$.assessment.knapsack.orderIds[0]").value(impossible))
            .andExpect(jsonPath("$.assessment.selectedOrderIds[0]").value(possible))
            .andExpect(jsonPath("$.assessment.alternatives[0].outcome").value("PROVEN_INFEASIBLE"))
            .andExpect(jsonPath("$.assessment.alternatives[0].checks[0].status").value("PROVEN_INFEASIBLE"))
            .andExpect(jsonPath("$.assessment.feasible").value(true))
            .andExpect(jsonPath("$.stale").value(false)));
        mvc.perform(get("/api/v1/factory/order-selection/" + review).with(httpBasic("sales", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.assessment.selectedOrderIds[0]").value(possible))
            .andExpect(jsonPath("$.assessment.schedule").isEmpty());
        send("inventory", "/stock", Map.of("material", "UNAVAILABLE-ALT-MAT", "origin", "ALT-LOT-2", "lengthMm", 1000,
            "units", 1, "unitCost", "100.00", "receiptReference", "ALT-RECEIPT-2", "grade", "6063", "profile", "30 MM TUBE"))
            .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/factory/order-selection/" + review).with(httpBasic("manager", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.stale").value(true));
        send("manager", "/order-selection/" + review + "/approve", Map.of()).andExpect(status().isConflict());
        var refreshed = send("manager", "/order-selection", request).andExpect(status().isCreated())
            .andExpect(jsonPath("$.assessment.selectedOrderIds[0]").value(impossible));
        send("manager", "/order-selection/" + id(refreshed) + "/approve", Map.of()).andExpect(status().isOk());
    }

    @Test void explainsDeadlineAndResourceChecksIndependentlyOfStock() throws Exception {
        long order = acceptedCandidate("ALT-DEADLINE", "DEADLINE-MAT", "3000.00");
        send("inventory", "/stock", Map.of("material", "DEADLINE-MAT", "origin", "DEADLINE-LOT", "lengthMm", 1000,
            "units", 1, "unitCost", "100.00", "receiptReference", "DEADLINE-RECEIPT", "grade", "6063", "profile", "30 MM TUBE"))
            .andExpect(status().isCreated());
        var request = new java.util.HashMap<String, Object>(Map.of("priority", List.of(order), "capacityMinutes", 8, "kerfMm", 3,
            "start", "2036-01-20T09:00:00", "end", "2036-01-20T18:00:00"));
        send("manager", "/order-selection", request).andExpect(status().isCreated())
            .andExpect(jsonPath("$.assessment.alternatives[0].checks[0].status").value("GREEDY_FEASIBLE"))
            .andExpect(jsonPath("$.assessment.alternatives[0].checks[1].stage").value("DEADLINE"))
            .andExpect(jsonPath("$.assessment.alternatives[0].outcome").value("PROVEN_INFEASIBLE"));
        request.put("start", "2036-01-06T20:00:00");
        request.put("end", "2036-01-06T21:00:00");
        send("manager", "/order-selection", request).andExpect(status().isCreated())
            .andExpect(jsonPath("$.assessment.alternatives[0].checks[1].stage").value("SCHEDULE"))
            .andExpect(jsonPath("$.assessment.alternatives[0].outcome").value("UNKNOWN"));
    }

    private long acceptedCandidate(String code, String material, String price) throws Exception {
        var component = Map.of("code", "PART", "material", material, "grade", "6063", "profile", "30 MM TUBE",
            "lengthMm", 900, "quantity", 1, "materialCostPerMeter", "100.00");
        var cut = Map.of("code", "CUT", "skill", "CUTTING", "minutesPerUnit", 8, "dependsOn", List.of());
        long revision = id(send("manager", "/products", Map.of("code", code, "name", code,
            "components", List.of(component), "operations", List.of(cut))).andExpect(status().isCreated()));
        long order = id(send("sales", "/product-enquiries", Map.of("customer", code, "quantity", 1,
            "productRevision", revision, "deliveryDate", "2036-01-19")).andExpect(status().isCreated()));
        send("sales", "/product-enquiries/" + order + "/quotes", Map.of("price", price,
            "otherDirectCost", "25.00", "validUntil", "2036-01-10")).andExpect(status().isCreated());
        send("manager", "/product-enquiries/" + order + "/quotes/1/approve", Map.of()).andExpect(status().isOk());
        send("sales", "/product-enquiries/" + order + "/quotes/1/accept", Map.of()).andExpect(status().isOk());
        return order;
    }

    @Test void sandboxKeepsThePlanningVersionAndOperationalTablesUnchanged() throws Exception {
        long version = id(publish("SANDBOX-FRAME", "Scenario frame", List.of()).andExpect(status().isCreated()));
        send("inventory", "/stock", Map.of("material","AL-30","origin","SCENARIO-LOT","lengthMm",6000,"units",1,
            "unitCost","600.00","receiptReference","CATALOGUE-SCENARIO","grade","6063","profile","30 MM TUBE"))
            .andExpect(status().isCreated());
        long planning = jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1",Long.class);
        var tables = List.of("factory_orders","stock_units","assignments","invoices","stock_movements","order_financial_records");
        var before = tables.stream().map(table -> jdbc.queryForObject("SELECT COUNT(*) FROM " + table,Long.class)).toList();
        var request = Map.of("name","Higher material cost","allowRemnants",false,"materialPriceMultiplier","1.50",
            "baseline",Map.of("priority",List.of(),"capacityMinutes",120,"kerfMm",3,"start","2036-01-06T09:00:00","end","2036-01-06T18:00:00"),
            "newOrder",Map.of("productRevision",version,"quantity",2,"deliveryDate","2036-01-19","price","5000.00","otherDirectCost","25.00"));
        long scenario=id(send("executive","/sandbox",request).andExpect(status().isCreated())
            .andExpect(jsonPath("$.report.status").value("BEST_VERIFIED_FEASIBLE_CANDIDATE"))
            .andExpect(jsonPath("$.report.alternatives[0].assessment.knapsack.contributionCents").value(399500))
            .andExpect(jsonPath("$.report.alternatives[0].assessment.economics.materialCost").value(721.80))
            .andExpect(jsonPath("$.report.alternatives[0].assessment.economics.contribution").value(3993.20)));
        mvc.perform(get("/api/v1/factory/sandbox/"+scenario).with(httpBasic("executive","forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.planningVersion").value(planning));
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
            "SELECT planning_version FROM factory_planning_state WHERE factory_id=1",Long.class)).isEqualTo(planning);
        org.assertj.core.api.Assertions.assertThat(tables.stream().map(table -> jdbc.queryForObject("SELECT COUNT(*) FROM " + table,Long.class)).toList())
            .isEqualTo(before);
    }

    @Test void replaysSavedInputsAfterLiveStockRatesAndCommitmentsChange() throws Exception {
        var part = Map.of("code", "REPLAY-PART", "material", "REPLAY-MAT", "grade", "6063", "profile", "30 MM TUBE",
            "lengthMm", 1200, "quantity", 2, "materialCostPerMeter", "100.00");
        var route = Map.of("code", "CUT", "skill", "CUTTING", "minutesPerUnit", 8, "dependsOn", List.of());
        long revision = id(send("manager", "/products", Map.of("code", "REPLAY-FRAME", "name", "Replay frame",
            "components", List.of(part), "operations", List.of(route))).andExpect(status().isCreated()));
        var receipt = Map.of("material","REPLAY-MAT","origin","REPLAY-LOT","lengthMm",6000,"units",1,
            "unitCost","600.00","receiptReference","REPLAY-RECEIPT","grade","6063","profile","30 MM TUBE");
        send("inventory", "/stock", receipt).andExpect(status().isCreated());
        var input = Map.of("name","Replay witness","allowRemnants",true,"materialPriceMultiplier","1.20",
            "baseline",Map.of("priority",List.of(),"capacityMinutes",120,"kerfMm",3,
                "start","2036-01-13T09:00:00","end","2036-01-13T18:00:00"),
            "newOrder",Map.of("productRevision",revision,"quantity",2,"deliveryDate","2036-01-19",
                "price","5000.00","otherDirectCost","25.00"));
        var original = send("executive", "/sandbox", input).andExpect(status().isCreated())
            .andExpect(jsonPath("$.report.status").value("BEST_VERIFIED_FEASIBLE_CANDIDATE")).andReturn();
        var saved = json.readTree(original.getResponse().getContentAsString());
        long id = saved.path("id").asLong();
        long originalVersion = saved.path("planningVersion").asLong();
        mvc.perform(post("/api/v1/assignments").with(httpBasic("manager","forgeflow-demo")).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(Map.of("workOrder","CUT-1048",
                "employeeId",1,"machineId",1,"scheduledStart","2036-01-13T09:00:00","scheduledEnd","2036-01-13T10:00:00"))))
            .andExpect(status().isCreated());
        send("manager", "/disruptions", Map.of("kind","MACHINE","resourceId",1,"resolved",false,"reason","Replay changed live state"))
            .andExpect(status().isNoContent());
        send("manager", "/disruptions", Map.of("kind","MACHINE","resourceId",2,"resolved",false,"reason","Replay changed live state"))
            .andExpect(status().isNoContent());
        try {
            jdbc.update("UPDATE stock_units SET cost=900 WHERE origin_ref='REPLAY-LOT'");
            // Insert a rate revision without replacing the historical revision used by the saved inputs.
            long rate = jdbc.queryForObject("SELECT COALESCE(MAX(revision),0)+1 FROM factory_profile_revisions", Long.class);
            jdbc.update("""
                INSERT INTO factory_profile_revisions (revision,name,address,currency,operating_status,labour_rate,machine_rate,effective_epoch,actor)
                VALUES (?,'Replay rate','Fixture address','INR','ACTIVE',900,550,1,'fixture')
                """, rate);
            try {
                var tables = List.of("factory_orders","stock_units","assignments","purchase_orders","shipments",
                    "invoices","stock_movements","order_financial_records","factory_scenarios","factory_scenario_inputs");
                var before = tables.stream().map(table -> jdbc.queryForObject("SELECT COUNT(*) FROM " + table,Long.class)).toList();
                long liveVersion = jdbc.queryForObject("SELECT planning_version FROM factory_planning_state WHERE factory_id=1",Long.class);
                org.assertj.core.api.Assertions.assertThat(liveVersion).isGreaterThan(originalVersion);
                String endpoint = "/api/v1/factory/sandbox/" + id;
                var replay = mvc.perform(get(endpoint + "/replay").with(httpBasic("executive","forgeflow-demo")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("MATCH")).andReturn();
                org.assertj.core.api.Assertions.assertThat(json.readTree(replay.getResponse().getContentAsString()).path("recomputed"))
                    .isEqualTo(saved.path("report"));
                mvc.perform(get(endpoint + "/replay").with(httpBasic("sales","forgeflow-demo")))
                    .andExpect(status().isForbidden());
                org.assertj.core.api.Assertions.assertThat(tables.stream().map(table ->
                    jdbc.queryForObject("SELECT COUNT(*) FROM " + table,Long.class)).toList()).isEqualTo(before);
                org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
                    "SELECT planning_version FROM factory_planning_state WHERE factory_id=1",Long.class)).isEqualTo(liveVersion);
                long legacy = jdbc.queryForObject("SELECT MAX(id)+1 FROM factory_scenarios", Long.class);
                jdbc.update("""
                    INSERT INTO factory_scenarios (id,name,planning_version,created_by,created_epoch,result_json)
                    SELECT ?,name,planning_version,created_by,created_epoch,result_json FROM factory_scenarios WHERE id=?
                    """, legacy, id);
                mvc.perform(get("/api/v1/factory/sandbox/" + legacy).with(httpBasic("executive","forgeflow-demo")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.snapshot").isEmpty());
                mvc.perform(get("/api/v1/factory/sandbox/" + legacy + "/replay").with(httpBasic("executive","forgeflow-demo")))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNAVAILABLE"));
            } finally {
                jdbc.update("DELETE FROM factory_profile_revisions WHERE revision=?", rate);
            }
        } finally {
            send("manager", "/disruptions", Map.of("kind","MACHINE","resourceId",1,"resolved",true,"reason","Reset replay fixture"))
                .andExpect(status().isNoContent());
            send("manager", "/disruptions", Map.of("kind","MACHINE","resourceId",2,"resolved",true,"reason","Reset replay fixture"))
                .andExpect(status().isNoContent());
        }
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void reportsIncompatiblePoliciesAndIncompleteSnapshotsExplicitly() throws Exception {
        long scenario = jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM factory_scenarios", Long.class);
        jdbc.update("""
            INSERT INTO factory_scenarios (id,name,planning_version,created_by,created_epoch,result_json)
            VALUES (?,'Replay compatibility witness',0,'fixture',1,'{"status":"HISTORICAL"}')
            """,scenario);
        String url="/api/v1/factory/sandbox/"+scenario+"/replay";
        mvc.perform(get(url).with(httpBasic("executive","forgeflow-demo"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UNAVAILABLE"));
        jdbc.update("INSERT INTO factory_scenario_inputs VALUES (?,'future-policy',1,'{}')",scenario);
        mvc.perform(get(url).with(httpBasic("executive","forgeflow-demo"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("INCOMPATIBLE"));
        jdbc.update("UPDATE factory_scenario_inputs SET policy_version='factory-selection-v1' WHERE scenario_id=?",scenario);
        mvc.perform(get(url).with(httpBasic("executive","forgeflow-demo"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UNAVAILABLE"));
    }

    private org.springframework.test.web.servlet.ResultActions send(String who, String path, Object data) throws Exception {
        return mvc.perform(post("/api/v1/factory" + path).with(httpBasic(who, "forgeflow-demo")).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(data)));
    }

    private long id(org.springframework.test.web.servlet.ResultActions response) throws Exception {
        return json.readTree(response.andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private org.springframework.test.web.servlet.ResultActions publish(String code, String label, List<String> cutDependencies) throws Exception {
        var component = Map.of("code", "FRAME-LEG", "material", "AL-30", "grade", "6063", "profile", "30 MM TUBE",
            "lengthMm", 1200, "quantity", 2, "materialCostPerMeter", "100.00");
        var cut = Map.of("code", "CUT", "skill", "CUTTING", "minutesPerUnit", 8, "dependsOn", cutDependencies);
        var check = Map.of("code", "CHECK", "skill", "CUTTING", "minutesPerUnit", 5, "dependsOn", List.of("CUT"));
        return mvc.perform(post("/api/v1/factory/products").with(httpBasic("manager", "forgeflow-demo")).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(
                Map.of("code", code, "name", label, "components", List.of(component), "operations", List.of(cut, check)))));
    }
    private void setTimeToSlotStart(long job) {
        long start = jdbc.queryForObject("SELECT start_epoch FROM assignments WHERE id=?", Long.class, job);
        org.mockito.Mockito.doReturn(Instant.ofEpochSecond(start)).when(time).nowInstant();
    }

}
