package com.opssphere.security;

import com.opssphere.common.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class LoginRateLimiterTest {

    private final LoginRateLimiter limiter = new LoginRateLimiter(3, 15);
    private final Instant now = Instant.now();

    @Test
    void allowsAttemptsBelowThreshold() {
        limiter.check("a|1.1.1.1", now);
        limiter.recordFailure("a|1.1.1.1", now);
        limiter.recordFailure("a|1.1.1.1", now);
        limiter.check("a|1.1.1.1", now);
    }

    @Test
    void blocksAtThresholdWith429() {
        limiter.recordFailure("b|1.1.1.1", now);
        limiter.recordFailure("b|1.1.1.1", now);
        limiter.recordFailure("b|1.1.1.1", now);

        ApiException ex = assertThrows(ApiException.class, () -> limiter.check("b|1.1.1.1", now));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
        assertEquals("RATE_LIMITED", ex.getCode());
    }

    @Test
    void windowExpiryClearsTheCounter() {
        limiter.recordFailure("c|1.1.1.1", now);
        limiter.recordFailure("c|1.1.1.1", now);
        limiter.recordFailure("c|1.1.1.1", now);

        limiter.check("c|1.1.1.1", now.plusSeconds(16 * 60));
    }

    @Test
    void successClearsTheCounter() {
        limiter.recordFailure("d|1.1.1.1", now);
        limiter.recordFailure("d|1.1.1.1", now);
        limiter.recordFailure("d|1.1.1.1", now);
        limiter.recordSuccess("d|1.1.1.1");

        limiter.check("d|1.1.1.1", now);
    }

    @Test
    void keysAreIsolatedPerEmailAndIp() {
        limiter.recordFailure("e|1.1.1.1", now);
        limiter.recordFailure("e|1.1.1.1", now);
        limiter.recordFailure("e|1.1.1.1", now);

        limiter.check("e|2.2.2.2", now);
        limiter.check("f|1.1.1.1", now);
        assertThrows(ApiException.class, () -> limiter.check("e|1.1.1.1", now));
    }
}
