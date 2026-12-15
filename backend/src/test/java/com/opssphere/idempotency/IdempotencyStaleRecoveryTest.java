package com.opssphere.idempotency;

import com.opssphere.common.exception.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 8 reliability: abandoned PROCESSING claims (crash between the
 * business commit and the replay-persistence write) must not lock the key
 * for the whole TTL window.
 */
@SpringBootTest
class IdempotencyStaleRecoveryTest {

    @Autowired
    private IdempotencyService service;

    @Autowired
    private IdempotencyKeyRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final long USER = 1L;
    private static final String OP = "STALE_TEST";

    @BeforeEach
    @AfterEach
    void removeLeftoverRows() {
        // Crashed/failed runs must not poison the next one with a duplicate key.
        jdbcTemplate.update("DELETE FROM idempotency_keys WHERE user_id = ? AND operation = ?",
                USER, OP);
    }

    @Test
    void freshProcessingClaimStillReturnsInProgress() {
        String fingerprint = service.fingerprint("fresh-payload");
        IdempotencyKey row = repository.saveAndFlush(new IdempotencyKey(
                USER, OP, "stale-test-fresh", fingerprint, Instant.now().plusSeconds(600)));

        assertThatThrownBy(() -> service.execute(
                USER, OP, "stale-test-fresh", fingerprint, () -> "should-not-run", 201, String.class))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode())
                        .isEqualTo("IDEMPOTENCY_IN_PROGRESS"));

        repository.delete(row);
        repository.flush();
    }

    @Test
    void staleProcessingClaimIsRecoveredAndWorkRuns() {
        String fingerprint = service.fingerprint("stale-payload");
        IdempotencyKey row = repository.saveAndFlush(new IdempotencyKey(
                USER, OP, "stale-test-stale", fingerprint, Instant.now().plusSeconds(600)));
        // Backdate past the 300 s processing timeout to simulate a crash
        // that left the claim behind.
        jdbcTemplate.update(
                "UPDATE idempotency_keys SET created_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(900)), row.getId());

        IdempotencyService.Result<String> result = service.execute(
                USER, OP, "stale-test-stale", fingerprint, () -> "work-ran", 201, String.class);

        assertThat(result.body()).isEqualTo("work-ran");
        assertThat(result.status()).isEqualTo(201);
        assertThat(result.replayed()).isFalse();

        // The stale row was deleted and replaced by a fresh claim — look it
        // up by its logical identity, not the old row id.
        IdempotencyKey reloaded = repository
                .findByUserIdAndOperationAndIdempotencyKey(USER, OP, "stale-test-stale")
                .orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(IdempotencyStatus.COMPLETED);
        assertThat(reloaded.getResponseBody()).contains("work-ran");

        repository.delete(reloaded);
        repository.flush();
    }
}
