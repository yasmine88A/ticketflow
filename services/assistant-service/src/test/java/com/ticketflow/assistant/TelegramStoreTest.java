package com.ticketflow.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class TelegramStoreTest {
    private static final Instant NOW = Instant.parse("2026-08-01T12:00:00Z");
    private JdbcTemplate jdbc;
    private TelegramStore store;
    private TransactionTemplate tx;

    @BeforeEach
    void setup() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(source).load().migrate();
        jdbc = new JdbcTemplate(source);
        store = new TelegramStore(jdbc);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @Test
    void newerCodeReplacesOldCodeAndRevocationRemovesBothLinkAndPendingCode() {
        var old = transaction(() -> store.issue("alice", NOW));
        var current = transaction(() -> store.issue("alice", NOW));
        assertEquals(TelegramStore.Update.INVALID_CODE, transaction(() -> store.accept(1, 10, old.value(), NOW)));
        assertEquals(TelegramStore.Update.LINKED, transaction(() -> store.accept(2, 10, current.value(), NOW)));
        assertTrue(store.linked("alice"));
        var pending = transaction(() -> store.issue("alice", NOW));
        tx.executeWithoutResult(status -> store.revoke("alice"));
        assertFalse(store.linked("alice"));
        assertEquals(TelegramStore.Update.INVALID_CODE, transaction(() -> store.accept(3, 10, pending.value(), NOW)));
    }

    @Test
    void aLateCodeAndAnAlreadyLinkedChatCannotSwitchOwner() {
        var old = transaction(() -> store.issue("alice", NOW));
        assertEquals(TelegramStore.Update.INVALID_CODE, transaction(() -> store.accept(1, 10, old.value(), old.expiresAt())));
        var alice = transaction(() -> store.issue("alice", NOW.plusSeconds(600)));
        var bob = transaction(() -> store.issue("bob", NOW.plusSeconds(600)));
        assertEquals(TelegramStore.Update.LINKED, transaction(() -> store.accept(2, 10, alice.value(), alice.expiresAt().minusSeconds(1))));
        assertEquals(TelegramStore.Update.INVALID_CODE, transaction(() -> store.accept(3, 10, bob.value(), bob.expiresAt().minusSeconds(1))));
        assertEquals("alice", store.owner(10).orElseThrow());
        assertFalse(store.linked("bob"));
    }

    @Test
    void concurrentLinkIsUsedOnceAndUpdateReplayIsIgnoredAcrossStoreInstances() throws Exception {
        var code = transaction(() -> store.issue("alice", NOW));
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<TelegramStore.Update> first = () -> transaction(() -> store.accept(1, 10, code.value(), NOW));
            Callable<TelegramStore.Update> second = () -> transaction(() -> store.accept(2, 20, code.value(), NOW));
            var attempts = pool.invokeAll(List.of(first, second), 5, TimeUnit.SECONDS);
            var results = List.of(attempts.get(0).get(), attempts.get(1).get());
            assertTrue(results.contains(TelegramStore.Update.LINKED));
            assertTrue(results.contains(TelegramStore.Update.INVALID_CODE));
        }
        var restarted = new TelegramStore(jdbc);
        assertEquals(TelegramStore.Update.IGNORE, transaction(() -> restarted.accept(1, 10, null, NOW)));
        assertEquals(TelegramStore.Update.IGNORE, transaction(() -> restarted.accept(2, 20, null, NOW)));
    }

    private <T> T transaction(Supplier<T> operation) { return tx.execute(status -> operation.get()); }
}
