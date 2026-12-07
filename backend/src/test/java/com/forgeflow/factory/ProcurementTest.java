package com.forgeflow.factory;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProcurementTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test void inspectedPartialReceiptCreatesOnlyAcceptedStockAndReplaysExactlyOnce() throws Exception {
        long supplier = id(send("manager", "/suppliers", Map.of("name","Fictional supplier","contact","Test Contact","details","orders@example.invalid")));
        long spec = id(send("manager", "/suppliers/" + supplier + "/specifications",
            Map.of("material","PO-AL", "grade","6063", "profile","TUBE","lengthMm",6000,"unitCost","400.00")));
        long purchase = id(send("manager", "/purchases", Map.of("supplierId",supplier,"expectedDate","2036-01-06",
            "lines",List.of(Map.of("specId",spec,"units",3)))));
        send("manager", "/purchases/" + purchase + "/approve", Map.of()).andExpect(status().isOk());
        var placed = send("manager", "/purchases/" + purchase + "/place", Map.of("reference","ORDER-TEST"))
            .andExpect(status().isOk()).andReturn();
        long line = json.readTree(placed.getResponse().getContentAsString()).get("lines").get(0).get("id").asLong();
        var body = Map.of("operationReference","INSPECTED-1","supplierLot","SHARED LOT","accepted",1,"rejected",1,"notes","One bent","location","RACK 1");
        String path = "/purchase-lines/" + line + "/receipts";
        var first = send("inventory", path, body).andExpect(status().isCreated()).andReturn();
        var retry = send("inventory", path, body).andExpect(status().isCreated()).andReturn();
        assertThat(first.getResponse().getContentAsString()).isEqualTo(retry.getResponse().getContentAsString());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_units WHERE material='PO-AL'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT accepted_units FROM purchase_lines WHERE id=?", Integer.class,line)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM purchase_orders WHERE id=?", String.class,purchase)).isEqualTo("PARTIAL");
        send("inventory", path, Map.of("operationReference","INSPECTED-2","supplierLot","SHARED LOT","accepted",2,"rejected",0,"notes","Replacements pass"))
            .andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT status FROM purchase_orders WHERE id=?", String.class,purchase)).isEqualTo("RECEIVED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_units WHERE material='PO-AL'", Integer.class)).isEqualTo(3);
    }
    private org.springframework.test.web.servlet.ResultActions send(String actor,String path,Object payload) throws Exception {
        return mvc.perform(post("/api/v1/factory" + path).with(httpBasic(actor,"forgeflow-demo")).with(csrf())
            .contentType("application/json").content(json.writeValueAsBytes(payload)));
    }
    private long id(org.springframework.test.web.servlet.ResultActions response) throws Exception {
        return json.readTree(response.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
    }
}
