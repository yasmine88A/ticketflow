package com.ticketflow.customerservice.controllers;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class MyProfileTests {
    @Autowired MockMvc http;

    @Test void repeatedInitializationKeepsOneProfileForTheSubjectAndDoesNotLinkByEmail() throws Exception {
        var customer = subject(UUID.randomUUID().toString());
        var path = "/api/v1/me/profile";
        var first = http.perform(put(path).with(customer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.emailVerified").value(false))
                .andReturn().getResponse().getContentAsString();
        var second = http.perform(put(path).with(customer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(second).isEqualTo(first);
        http.perform(get(path).with(subject(UUID.randomUUID().toString()))).andExpect(status().isNotFound());
        http.perform(get("/api/customers").with(customer)).andExpect(status().isForbidden());
        http.perform(put(path)).andExpect(status().isUnauthorized());
    }

    private RequestPostProcessor subject(String subject) {
        return jwt().jwt(token -> token.subject(subject).claim("email", "profil@example.test"))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
