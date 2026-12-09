package com.ticketflow.paymentservice;

import com.ticketflow.paymentservice.PaymentService.PaymentView;
import com.ticketflow.paymentservice.PaymentSimulator.Scenario;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {
    private final PaymentService payments;
    private final PaymentSimulator simulator;

    public PaymentController(PaymentService payments, PaymentSimulator simulator) {
        this.payments = payments;
        this.simulator = simulator;
    }

    @GetMapping("/simulation")
    public Map<String, Boolean> simulation() {
        return Map.of("enabled", simulator.enabled());
    }

    @PostMapping("/{bookingId}/simulate")
    public ResponseEntity<PaymentView> simulate(@PathVariable long bookingId,
            @RequestHeader("Idempotency-Key") UUID key, @Valid @RequestBody SimulationRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        var attempt = payments.simulate(bookingId, jwt.getSubject(), key, request.scenario());
        return ResponseEntity.status(attempt.status()).body(attempt.payment());
    }

    @GetMapping("/{bookingId}")
    public List<PaymentView> history(@PathVariable long bookingId, @AuthenticationPrincipal Jwt jwt) {
        return payments.history(bookingId, jwt.getSubject());
    }

    @GetMapping("/attempts/{id}")
    public PaymentView attempt(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return payments.find(id, jwt.getSubject()).view();
    }

    public record SimulationRequest(@NotNull Scenario scenario) {}
}
