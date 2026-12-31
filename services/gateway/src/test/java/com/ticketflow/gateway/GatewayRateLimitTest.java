package com.ticketflow.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class GatewayRateLimitTest {
    @Test
    void separatesBucketsAndResetsExpiredLimits() {
        var limiter = new GatewayRateLimit(10, 2, 3);
        long now = System.nanoTime();
        assertEquals(0, limiter.reserve("assistant:alice", 2, now));
        assertEquals(0, limiter.reserve("assistant:alice", 2, now));
        assertTrue(limiter.reserve("assistant:alice", 2, now) > 0);
        assertEquals(0, limiter.reserve("assistant:bob", 2, now));
        assertEquals(0, limiter.reserve("api:alice", 10, now));
        assertEquals(0, limiter.reserve("assistant:alice", 2, now + Duration.ofMinutes(1).toNanos()));
    }
}
