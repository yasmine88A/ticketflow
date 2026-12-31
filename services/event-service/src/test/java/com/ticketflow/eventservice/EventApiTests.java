package com.ticketflow.eventservice;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.clients.BookingReportClient;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.repositories.EventRepository;
import org.flywaydb.core.Flyway;
import java.sql.DriverManager;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Map;
import java.math.BigDecimal;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "TICKETFLOW_INVENTORY_TOKEN=tests-only-inventory-token-not-used-outside-test")
@AutoConfigureMockMvc
class EventApiTests {
    private static final String ADMIN = "/api/v1/admin/events";
    private static final String DETAILS = """
            {"name":"Festival TicketFlow","description":"Une scène et des ateliers.",
             "startsAt":"2027-06-20T18:30:00+01:00","venue":"Salle Horizon","category":"Musique",
             "capacity":160,"tiers":[{"label":"Standard","unitPriceMad":120.50,"capacity":160,"maxPerOrder":4}]}
            """;

    @Autowired MockMvc mvc;
    @Autowired EventRepository repository;
    @MockitoBean BookingReportClient reports;

    @Test void catalogueAndDetailsArePublicWithLegacyCompatibility() throws Exception {
        var event = new Event("Démo — Concert");
        event.setStatus(EventStatus.PUBLISHED);
        var item = repository.save(event);
        for (String prefix : new String[]{"/api/events", "/api/v1/events"}) {
            mvc.perform(get(prefix).param("q", "Concert")).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("Démo — Concert"));
            mvc.perform(get(prefix + "/" + item.getId())).andExpect(status().isOk());
        }
    }
    @Test void boundedPaginationAndMissingEvent() throws Exception {
        mvc.perform(get("/api/v1/events").param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events").param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/events/999999")).andExpect(status().isNotFound());
    }
    @Test void onlyAdminCanCreateEvenOnDirectOrLegacyApi() throws Exception {
        for (String path : new String[]{"/api/events", "/api/v1/events"}) {
            mvc.perform(post(path).contentType("application/json").content("{\"name\":\"Démo admin\"}"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post(path).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
                    .contentType("application/json").content("{\"name\":\"Démo admin\"}"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(path).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                    .contentType("application/json").content("{\"name\":\"Démo admin\"}"))
                    .andExpect(status().isCreated());
        }
    }

    @Test
    @Transactional
    void catalogueSortsByCreationBeforePaginatingWithOrWithoutSearch() throws Exception {
        long oldest = createCatalogueDraft("Tri de création — Premier", "2027-10-20T18:30:00+01:00");
        long middle = createCatalogueDraft("Tri de création — Deuxième", "2027-08-20T18:30:00+01:00");
        long recent = createCatalogueDraft("Tri de création — Troisième", "2027-07-20T18:30:00+01:00");
        long unrelated = createCatalogueDraft("Événement hors recherche", "2027-09-20T18:30:00+01:00");
        long draft = createCatalogueDraft("Tri de création — Nouvel événement", "2027-06-20T18:30:00+01:00");

        for (long id : new long[]{recent, middle, oldest, unrelated}) {
            mvc.perform(post(ADMIN + "/" + id + "/publish").with(admin())).andExpect(status().isOk());
        }
        String catalogue = "/api/v1/events";
        String query = "tri de création";
        mvc.perform(get(catalogue + "/" + draft)).andExpect(status().isNotFound());
        mvc.perform(get(catalogue).param("size", "2")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(unrelated)).andExpect(jsonPath("$[1].id").value(recent));
        mvc.perform(get(catalogue).param("size", "2").param("page", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(middle)).andExpect(jsonPath("$[1].id").value(oldest));
        mvc.perform(get(catalogue).param("q", query).param("size", "2")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(recent)).andExpect(jsonPath("$[1].id").value(middle));
        mvc.perform(get(catalogue).param("q", query).param("size", "2").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(oldest));

        mvc.perform(post(ADMIN + "/" + draft + "/publish").with(admin())).andExpect(status().isOk());
        mvc.perform(get(catalogue).param("size", "2")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(draft)).andExpect(jsonPath("$[1].id").value(unrelated));
        mvc.perform(get(catalogue).param("size", "2").param("page", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(recent)).andExpect(jsonPath("$[1].id").value(middle));
        mvc.perform(get(catalogue).param("q", query).param("size", "2")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(draft)).andExpect(jsonPath("$[1].id").value(recent));
        mvc.perform(get(catalogue).param("q", query).param("size", "2").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(middle)).andExpect(jsonPath("$[1].id").value(oldest));
    }

    @Test void adminLifecycleFiltersDraftsBeforePaginationAndPublicDetail() throws Exception {
        var draft = repository.save(new Event("Cycle de publication brouillon"));
        var create = mvc.perform(post(ADMIN).with(admin()).contentType("application/json")
                        .content(DETAILS.replace("Festival TicketFlow", "Cycle de publication visible")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.event.capacity").value(160)).andReturn();
        long id = tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree(create.getResponse().getContentAsString()).path("event").path("id").asLong();
        String adminEvent = ADMIN + "/" + id;
        mvc.perform(get(ADMIN).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.event.id == " + id + ")].status").value("DRAFT"));
        mvc.perform(get(adminEvent).with(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.event.venue").value("Salle Horizon"));
        mvc.perform(put(adminEvent).with(admin()).contentType("application/json")
                        .content(DETAILS.replace("Festival TicketFlow", "Cycle de publication final")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.event.name").value("Cycle de publication final"));
        mvc.perform(get("/api/events/" + id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/events").param("q", "Cycle de publication"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        mvc.perform(post(adminEvent + "/publish").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(put(adminEvent).with(admin()).contentType("application/json").content(DETAILS))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/events").param("q", "Cycle de publication").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(id));
        mvc.perform(get("/api/v1/events/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.priceMad").value(120.50)).andExpect(jsonPath("$.status").doesNotExist());
        mvc.perform(get("/api/events/" + draft.getId())).andExpect(status().isNotFound());
        mvc.perform(post(adminEvent + "/unpublish").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"));
        for (String route : List.of("/api/events", "/api/v1/events")) {
            mvc.perform(get(route + "/" + id)).andExpect(status().isNotFound());
            mvc.perform(get(route).param("q", "Cycle de publication"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        }
    }

    @Test void rejectsEveryAdminOperationForNonAdministrators() throws Exception {
        var operations = List.of(
                get(ADMIN), get(ADMIN + "/1"),
                post(ADMIN).contentType("application/json").content(DETAILS),
                put(ADMIN + "/1").contentType("application/json").content(DETAILS),
                post(ADMIN + "/1/publish"), post(ADMIN + "/1/unpublish"), post(ADMIN + "/1/close"));
        for (var operation : operations) {
            mvc.perform(operation).andExpect(status().isUnauthorized());
            mvc.perform(operation.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    @Transactional
    void summaryAndPaginationRespectManagerAssignmentsWithoutReturningPersonalData() throws Exception {
        long assigned = createCatalogueDraft("Synthèse affectée", "2028-06-20T18:30:00+01:00");
        long outside = createCatalogueDraft("Synthèse hors périmètre", "2028-06-21T18:30:00+01:00");
        String summary = ADMIN + "/" + assigned + "/summary";
        var manager = jwt().jwt(token -> token.subject("manager-1")).authorities(new SimpleGrantedAuthority("ROLE_EVENT_MANAGER"));
        var otherManager = jwt().jwt(token -> token.subject("manager-2")).authorities(new SimpleGrantedAuthority("ROLE_EVENT_MANAGER"));
        mvc.perform(get(summary)).andExpect(status().isUnauthorized());
        mvc.perform(get(summary).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isForbidden());
        mvc.perform(get(summary).with(manager)).andExpect(status().isNotFound());
        mvc.perform(put(ADMIN + "/" + assigned + "/manager").with(manager).contentType("application/json")
                .content("{\"managerSubject\":\"manager-1\"}")).andExpect(status().isForbidden());
        mvc.perform(put(ADMIN + "/" + assigned + "/manager").with(admin()).contentType("application/json")
                .content("{\"managerSubject\":\"manager-1\"}")).andExpect(status().isNoContent());

        mvc.perform(get(ADMIN).with(manager).param("size", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].event.id").value(assigned))
                .andExpect(jsonPath("$.hasNext").value(false));
        mvc.perform(get(ADMIN + "/" + outside + "/summary").with(manager)).andExpect(status().isNotFound());
        mvc.perform(get(summary).with(otherManager)).andExpect(status().isNotFound());
        mvc.perform(get(ADMIN + "/" + assigned).with(manager)).andExpect(status().isOk());
        mvc.perform(get(ADMIN + "/" + outside).with(manager)).andExpect(status().isNotFound());
        verifyNoInteractions(reports);

        var sold = new BigDecimal("60.00");
        when(reports.summary(eq(assigned), anyString(), anyString()))
                .thenReturn(new BookingReportClient.Report(Map.of("CANCELLED", 1L), sold, sold), null);
        mvc.perform(get(summary).with(manager)).andExpect(status().isOk())
                .andExpect(jsonPath("$.inventory.capacity").value(160))
                .andExpect(jsonPath("$.inventory.available").value(0))
                .andExpect(jsonPath("$.reservationsByStatus.CANCELLED").value(1))
                .andExpect(jsonPath("$.grossMad").value(60)).andExpect(jsonPath("$.refundedMad").value(60))
                .andExpect(jsonPath("$.netMad").value(0)).andExpect(jsonPath("$.calculatedAt").isString())
                .andExpect(jsonPath("$.managerSubject").doesNotExist()).andExpect(jsonPath("$.email").doesNotExist());
        mvc.perform(get(summary).with(manager)).andExpect(status().isServiceUnavailable());
    }

    @Test void validatesPricingAndCapacityAndRequiresCompleteDraftForPublication() throws Exception {
        for (String invalid : List.of(DETAILS.replace("120.50", "-2"), DETAILS.replace("120.50", "1.012"),
                DETAILS.replace("160", "0"), DETAILS.replace("160", "1.5"), DETAILS.replace("Salle Horizon", "  "),
                DETAILS.replace("2027-06-20T18:30:00+01:00", "hier"))) {
            mvc.perform(post(ADMIN).with(admin()).contentType("application/json").content(invalid))
                    .andExpect(status().isBadRequest());
        }
        var legacyDraft = repository.save(new Event("Brouillon incomplet"));
        mvc.perform(post(ADMIN + "/" + legacyDraft.getId() + "/publish").with(admin()))
                .andExpect(status().isConflict());
    }

    @Test void backfillsLegacyEventsWithoutMakingDraftsPublic() throws Exception {
        String url = "jdbc:h2:mem:pre-flyway-catalogue;DB_CLOSE_DELAY=-1";
        try (var connection = DriverManager.getConnection(url, "sa", ""); var sql = connection.createStatement()) {
            sql.execute("create table events (id bigint primary key, name varchar(255), publication_status enum('DRAFT','PUBLISHED'))");
            sql.execute("insert into events values (21,'Ancien',null), (22,'Brouillon','DRAFT')");
            var flyway = Flyway.configure().dataSource(url, "sa", "").baselineVersion("0").baselineOnMigrate(true).load();
            flyway.migrate();
            flyway.migrate();
            try (var rows = sql.executeQuery("select id,name,publication_status from events order by id")) {
                org.assertj.core.api.Assertions.assertThat(rows.next()).isTrue();
                org.assertj.core.api.Assertions.assertThat(rows.getLong(1)).isEqualTo(21);
                org.assertj.core.api.Assertions.assertThat(rows.getString(2)).isEqualTo("Ancien");
                org.assertj.core.api.Assertions.assertThat(rows.getString(3)).isEqualTo("PUBLISHED");
                org.assertj.core.api.Assertions.assertThat(rows.next()).isTrue();
                org.assertj.core.api.Assertions.assertThat(rows.getString(3)).isEqualTo("DRAFT");
            }
        }
    }

    @Test void internalInventoryRequiresServiceCredentialEvenForAnAdmin() throws Exception {
        String path = "/internal/inventory/holds/" + java.util.UUID.randomUUID();
        String request = """
                {"eventId":999999,"tierId":1,"quantity":1,"requestedUntil":"2027-06-20T18:30:00Z"}
                """;
        mvc.perform(put(path).with(admin()).contentType("application/json").content(request))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(path).header("X-TicketFlow-Inventory-Token", "tests-only-inventory-token-not-used-outside-test")
                .contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("NOT_FOUND"));
    }

    private RequestPostProcessor admin() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private long createCatalogueDraft(String name, String startsAt) throws Exception {
        var response = mvc.perform(post(ADMIN).with(admin()).contentType("application/json")
                        .content(DETAILS.replace("Festival TicketFlow", name)
                                .replace("2027-06-20T18:30:00+01:00", startsAt)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT")).andReturn();
        return tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree(response.getResponse().getContentAsString()).path("event").path("id").asLong();
    }
}
