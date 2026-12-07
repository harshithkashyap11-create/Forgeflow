package com.forgeflow.factory;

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

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class StockReturnTest {
    @Autowired FactoryStore store;
    @Autowired MockMvc mvc; @Autowired ObjectMapper json;
    private org.springframework.test.web.servlet.ResultActions send(String who, String path, Object data) throws Exception {
        return mvc.perform(post("/api/v1/factory"+path).with(httpBasic(who,"forgeflow-demo")).with(csrf()).contentType("application/json").content(json.writeValueAsBytes(data)));
    }
    @Test void missingReceiptIdentityCannotChangeStock() throws Exception {
        var receipt = Map.of("material", "NOIDENTITY", "origin", "SHARED-LOT", "lengthMm", 6000,
            "units", 2, "unitCost", "600.00");
        send("inventory", "/stock", receipt).andExpect(status().isBadRequest());
        org.assertj.core.api.Assertions.assertThat(store.available("NOIDENTITY")).isEmpty();
    }
    @Test void receiptRetryUsesSameStockAndRejectsChangedPayload() throws Exception {
        var receipt = Map.of("material", "RETRY", "origin", "SHARED-LOT", "lengthMm", 6000,
            "units", 2, "unitCost", "600.00", "receiptReference", "RECEIPT-RETRY-1");
        var first = send("inventory", "/stock", receipt).andExpect(status().isCreated()).andReturn();
        var retry = send("inventory", "/stock", receipt).andExpect(status().isCreated()).andReturn();
        long firstId = json.readTree(first.getResponse().getContentAsString()).get("firstStockId").asLong();
        org.assertj.core.api.Assertions.assertThat(json.readTree(retry.getResponse().getContentAsString()).get("firstStockId").asLong()).isEqualTo(firstId);
        org.assertj.core.api.Assertions.assertThat(store.jdbc.queryForObject("SELECT COUNT(*) FROM stock_units WHERE material='RETRY'", Integer.class)).isEqualTo(2);
        var changed = Map.of("material", "RETRY", "origin", "SHARED-LOT", "lengthMm", 6000,
            "units", 1, "unitCost", "600.00", "receiptReference", "RECEIPT-RETRY-1");
        send("inventory", "/stock", changed).andExpect(status().isConflict());
    }
    @Test void concurrentReceiptRetriesCreateStockOnlyOnce() throws Exception {
        var body = Map.of("material", "RACERECEIPT", "origin", "LOT-RACE", "lengthMm", 6000,
            "units", 2, "unitCost", "600.00", "receiptReference", "RECEIPT-RACE-1");
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> { start.await(); return send("inventory", "/stock", body).andExpect(status().isCreated()).andReturn(); });
            var second = workers.submit(() -> { start.await(); return send("inventory", "/stock", body).andExpect(status().isCreated()).andReturn(); });
            start.countDown();
            long firstId = json.readTree(first.get(15, java.util.concurrent.TimeUnit.SECONDS).getResponse().getContentAsString()).get("firstStockId").asLong();
            long secondId = json.readTree(second.get(15, java.util.concurrent.TimeUnit.SECONDS).getResponse().getContentAsString()).get("firstStockId").asLong();
            org.assertj.core.api.Assertions.assertThat(firstId).isEqualTo(secondId);
            org.assertj.core.api.Assertions.assertThat(store.jdbc.queryForObject("SELECT COUNT(*) FROM stock_units WHERE material='RACERECEIPT'", Integer.class)).isEqualTo(2);
        }
    }
    @Test void returnedReceiptIsRemovedOnceFromAvailableStock() throws Exception {
        var receipt = send("inventory", "/stock", Map.of("material","RETURNTEST","origin","LOT-RETURN","lengthMm",6000,"units",1,"unitCost","600.00","receiptReference","RETURN-RECEIPT-1")).andExpect(status().isCreated()).andReturn();
        long id=json.readTree(receipt.getResponse().getContentAsString()).get("firstStockId").asLong();
        var body=Map.of("reference","RETURN-1","reason","Wrong specification");
        send("sales", "/stock/"+id+"/return", body).andExpect(status().isForbidden());
        send("inventory", "/stock/"+id+"/return", body).andExpect(status().isCreated());
        send("inventory", "/stock/"+id+"/return", body).andExpect(status().isConflict());
        org.assertj.core.api.Assertions.assertThat(store.available("RETURNTEST")).isEmpty();
        mvc.perform(get("/api/v1/factory").with(httpBasic("manager","forgeflow-demo")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.stock[?(@.id == " + id + ")].status").value("RETURNED"));
    }
}
