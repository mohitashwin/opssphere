package com.opssphere.security;

import com.opssphere.common.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory login rate limiter: max failed attempts per email|IP within a
 * sliding window; successful login clears the counter.
 * Limitation (documented): per-instance state, resets on restart.
 */
@Component
public class LoginRateLimiter {

    private final int maxAttempts;
    private final Duration window;
    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();

    public LoginRateLimiter(
            @Value("${opssphere.security.login.max-attempts:5}") int maxAttempts,
            @Value("${opssphere.security.login.window-minutes:15}") long windowMinutes) {
        this.maxAttempts = maxAttempts;
        this.window = Duration.ofMinutes(windowMinutes);
    }

    public void check(String key, Instant now) {
        Attempt attempt = attempts.get(key);
        if (attempt == null) {
            return;
        }
        if (now.isAfter(attempt.windowStart().plus(window))) {
            attempts.remove(key);
            return;
        }
        if (attempt.count() >= maxAttempts) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many failed login attempts. Try again later.");
        }
    }

    public void recordFailure(String key, Instant now) {
        attempts.compute(key, (k, existing) -> {
            if (existing == null || now.isAfter(existing.windowStart().plus(window))) {
                return new Attempt(1, now);
            }
            return new Attempt(existing.count() + 1, existing.windowStart());
        });
    }

    public void recordSuccess(String key) {
        attempts.remove(key);
    }

    private record Attempt(int count, Instant windowStart) {
    }
}
