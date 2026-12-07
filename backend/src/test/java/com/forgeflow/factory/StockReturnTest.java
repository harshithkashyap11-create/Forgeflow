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
    @Test void returnedReceiptIsRemovedOnceFromAvailableStock() throws Exception {
        var receipt = send("inventory", "/stock", Map.of("material","RETURNTEST","origin","LOT-RETURN","lengthMm",6000,"units",1,"unitCost","600.00")).andExpect(status().isCreated()).andReturn();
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
