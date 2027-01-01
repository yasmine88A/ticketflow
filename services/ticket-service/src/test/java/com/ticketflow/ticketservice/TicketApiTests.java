package com.ticketflow.ticketservice;

import com.ticketflow.ticketservice.TicketService.IssueRequest;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class TicketApiTests {
    @Autowired MockMvc http;
    @Autowired TicketService tickets;

    @Test void duplicateAndConcurrentEmissionPreserveOneRandomTicketPerPlaceAndOwner() throws Exception {
        var at = Instant.parse("2026-12-08T12:00:00Z");
        var request = new IssueRequest("alice", 77, "Atelier", "Standard", 2, at, at.plusSeconds(3600), "Rabat");
        var gate = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> issue = () -> { gate.await(); return tickets.issue(121, request).count(); };
            var first = pool.submit(issue);
            var second = pool.submit(issue);
            gate.countDown();
            assertThat(first.get(8, TimeUnit.SECONDS)).isEqualTo(2);
            assertThat(second.get(8, TimeUnit.SECONDS)).isEqualTo(2);
        }
        var original = tickets.mine("alice", 121L);
        assertThat(original).hasSize(2).extracting(TicketService.TicketView::code).doesNotHaveDuplicates()
                .allSatisfy(code -> assertThat(code.version()).isEqualTo(4));
        assertThat(tickets.issue(121, request).count()).isEqualTo(2);
        assertThat(tickets.mine("alice", 121L)).containsExactlyElementsOf(original);
        UUID code = original.getFirst().code();
        http.perform(get("/api/v1/me/tickets/{code}", code).with(customer("alice"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.venue").value("Rabat"));
        http.perform(get("/api/v1/me/tickets/{code}", code).with(customer("bob"))).andExpect(status().isNotFound());
        http.perform(get("/api/v1/me/tickets").param("bookingId", "121").with(customer("bob")))
                .andExpect(jsonPath("$.length()").value(0));
        http.perform(get("/api/v1/me/tickets")).andExpect(status().isUnauthorized());
    }

    @Test void customerTokenCannotIssueTicketsThroughTheInternalRoute() throws Exception {
        http.perform(put("/internal/tickets/bookings/122").with(customer("alice")).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"ownerSubject":"alice","eventId":77,"eventName":"Atelier","tierLabel":"Standard",
                         "quantity":1,"confirmedAt":"2026-12-08T12:00:00Z"}
                        """)).andExpect(status().isUnauthorized());
        assertThat(tickets.mine("alice", 122L)).isEmpty();
    }

    @Test void invalidationKeepsExistingCodesAndPreventsLateIssuance() throws Exception {
        var at = Instant.parse("2026-12-10T12:00:00Z");
        var request = new IssueRequest("alice", 77, "Atelier", "Standard", 1, at, at.plusSeconds(3600), "Rabat");
        assertThat(tickets.issue(123, request).count()).isEqualTo(1);
        var code = tickets.mine("alice", 123L).getFirst().code();
        tickets.invalidate(123);
        tickets.invalidate(123);
        http.perform(get("/api/v1/me/tickets/{code}", code).with(customer("alice")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INVALIDATED"));
        tickets.invalidate(124);
        assertThatThrownBy(() -> tickets.issue(124, request))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(tickets.mine("alice", 124L)).isEmpty();
        http.perform(put("/internal/tickets/bookings/123/invalidation").with(customer("alice")))
                .andExpect(status().isUnauthorized());
    }

    private RequestPostProcessor customer(String owner) {
        return jwt().jwt(token -> token.subject(owner)).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
