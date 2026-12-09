package com.ticketflow.paymentservice;

import com.ticketflow.paymentservice.PaymentSimulator.PaymentStatus;
import com.ticketflow.paymentservice.PaymentSimulator.Scenario;
import com.ticketflow.paymentservice.clients.BookingClient;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaymentPersistenceTests {
    @Test
    void paymentConstraintsSurviveClosingTheConnectionThatCreatedThem(@TempDir Path directory)
            throws Exception {
        String url = "jdbc:h2:file:" + directory.resolve("payments");

        var bookings = mock(BookingClient.class);
        var amount = new BigDecimal("120.00");
        when(bookings.quote(eq(168L), eq("alice"), anyString()))
                .thenReturn(new BookingClient.Quote("TEMPORARY", amount, Instant.now().plusSeconds(60)));
        when(bookings.authorize(eq(168L), any(), anyString(), eq(new BookingClient.Authorization("alice", amount))))
                .thenReturn(new BookingClient.Settlement("CONFIRMED", Instant.now()));
        var environment = new MockEnvironment();
        environment.setActiveProfiles("test");

        try (Connection paymentConnection = DriverManager.getConnection(url, "sa", "")) {
            try (Connection migrationConnection = DriverManager.getConnection(url, "sa", "")) {
                ScriptUtils.executeSqlScript(migrationConnection, new ClassPathResource("db/migration/V1__payment_attempts.sql"));
            }
            var sql = JdbcClient.create(new SingleConnectionDataSource(paymentConnection, true));
            var payments = new PaymentService(sql, bookings, new PaymentSimulator(environment),
                    "fixture-payment-identity-for-tests-only");
            assertThat(payments.simulate(168, "alice", UUID.randomUUID(), Scenario.FAILURE).payment().status())
                    .isEqualTo(PaymentStatus.FAILED);
            assertThat(payments.simulate(168, "alice", UUID.randomUUID(), Scenario.SUCCESS).payment().status())
                    .isEqualTo(PaymentStatus.SUCCEEDED);
            assertThatThrownBy(() -> sql.sql("update payment_attempts set status = 'INVALID'").update())
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(payments.history(168, "alice")).hasSize(2);
        }
    }

}
