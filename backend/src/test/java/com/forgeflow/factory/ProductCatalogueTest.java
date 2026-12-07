package com.forgeflow.factory;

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
    @Autowired ObjectMapper json;

    @Test void rejectsCyclicRoutesBeforeCreatingAProductRevision() throws Exception {
        publish("CYCLE", "Fictional cycle", List.of("CHECK")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/factory/products").with(httpBasic("sales", "forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.code == 'CYCLE')]").isEmpty());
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
}
