package com.ticketflow.paymentservice;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"demo", "production"})
class PaymentProductionTests {
    @Autowired MockMvc http;

    @Test void productionBlocksSimulationEvenWhenDemoProfileIsActive() throws Exception {
        var customer = jwt().jwt(token -> token.subject("alice"))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
        http.perform(get("/api/v1/payments/simulation").with(customer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        http.perform(post("/api/v1/payments/168/simulate").with(customer)
                .header("Idempotency-Key", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"scenario":"SUCCESS"}
                        """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Simulation désactivée."));
    }
}
