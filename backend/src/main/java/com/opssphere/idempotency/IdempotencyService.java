package com.opssphere.idempotency;

import com.opssphere.common.exception.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.function.Supplier;

/**
 * Server-side request idempotency (Phase 7, reliability).
 *
 * Flow for a request carrying an {@code Idempotency-Key} header:
 * <ol>
 *   <li>claim: insert a PROCESSING row — the unique constraint on
 *       (user, operation, key) makes exactly one concurrent request the
 *       winner;</li>
 *   <li>losers read the winner's row: COMPLETED → stored response replayed
 *       with the original status; PROCESSING → 409 IDEMPOTENCY_IN_PROGRESS;
 *       different payload → 409 IDEMPOTENCY_PAYLOAD_MISMATCH;</li>
 *   <li>after successful work the row stores status + body and becomes
 *       replayable; if the work fails the claim is released so the client
 *       can retry with the same key.</li>
 * </ol>
 * Keys expire after a configurable TTL (default 24h) and are swept by
 * {@link IdempotencyCleanupScheduler}. Requests without the header are
 * unaffected (backward compatible).
 */
@Service
public class IdempotencyService {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    private final IdempotencyKeyRepository repository;
    private final TransactionTemplate transactionTemplate;
    private final MeterRegistry meterRegistry;
    private final Duration ttl;
    private final Duration processingTimeout;
    private final tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.ObjectMapper();

    public IdempotencyService(
            IdempotencyKeyRepository repository,
            TransactionTemplate transactionTemplate,
            MeterRegistry meterRegistry,
            @Value("${opssphere.idempotency.ttl-hours:24}") long ttlHours,
            @Value("${opssphere.idempotency.processing-timeout-seconds:300}") long processingTimeoutSeconds) {
        this.repository = repository;
        this.transactionTemplate = transactionTemplate;
        this.meterRegistry = meterRegistry;
        this.ttl = Duration.ofHours(ttlHours);
        this.processingTimeout = Duration.ofSeconds(processingTimeoutSeconds);
    }

    /** Outcome of an idempotent execution: HTTP status plus deserialized body. */
    public record Result<T>(int status, T body, boolean replayed) {
    }

    /**
     * Runs {@code work} under idempotency protection when {@code key} is
     * present; otherwise runs it directly.
     *
     * @param successStatus HTTP status for a fresh successful execution
     *                      (replays always reuse the stored status)
     */
    public <T> Result<T> execute(long userId, String operation, String key,
                                 String fingerprint, Supplier<T> work,
                                 int successStatus, Class<T> responseType) {
        if (key == null || key.isBlank()) {
            return new Result<>(successStatus, work.get(), false);
        }
        String normalizedKey = key.trim();
        if (normalizedKey.length() > 100) {
            throw ApiException.badRequest("IDEMPOTENCY_KEY_TOO_LONG",
                    "Idempotency-Key must be at most 100 characters");
        }

        IdempotencyKey claimed = claim(userId, operation, normalizedKey, fingerprint);
        if (claimed == null) {
            // Phase 8: recover abandoned claims. If the business work already
            // committed but the replay row never did (crash between the two),
            // the row stays PROCESSING forever — a retry after the processing
            // timeout deletes it and claims cleanly instead of returning
            // 409 for the whole TTL window.
            if (clearStaleProcessing(userId, operation, normalizedKey)) {
                meterRegistry.counter("opssphere.idempotency.stale_claims").increment();
                claimed = claim(userId, operation, normalizedKey, fingerprint);
            }
        }
        if (claimed == null) {
            return resolveExisting(userId, operation, normalizedKey, fingerprint, responseType);
        }

        T body;
        try {
            body = work.get();
        } catch (RuntimeException ex) {
            release(claimed.getId());
            throw ex;
        }
        complete(claimed.getId(), successStatus, serialize(body));
        meterRegistry.counter("opssphere.idempotency.claims").increment();
        return new Result<>(successStatus, body, false);
    }

    /** SHA-256 hex fingerprint of the canonical JSON payload. */
    public String fingerprint(Object payload) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(serialize(payload).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Attempts to insert the PROCESSING claim in its own transaction.
     *
     * @return the fresh claim, or {@code null} when a row already exists
     */
    private IdempotencyKey claim(long userId, String operation, String key, String fingerprint) {
        Instant expiresAt = Instant.now().plus(ttl);
        try {
            return transactionTemplate.execute(status -> {
                IdempotencyKey row = new IdempotencyKey(userId, operation, key, fingerprint, expiresAt);
                return repository.saveAndFlush(row);
            });
        } catch (DataIntegrityViolationException dup) {
            return null;
        }
    }

    /**
     * Deletes a PROCESSING row older than the processing timeout.
     *
     * @return {@code true} when an abandoned claim was removed and the
     *         caller should retry the insert; {@code false} when no stale
     *         claim exists (fresh in-progress work or a COMPLETED row)
     */
    private boolean clearStaleProcessing(long userId, String operation, String key) {
        IdempotencyKey existing = repository
                .findByUserIdAndOperationAndIdempotencyKey(userId, operation, key)
                .orElse(null);
        if (existing == null || existing.getStatus() != IdempotencyStatus.PROCESSING
                || !existing.getCreatedAt().isBefore(Instant.now().minus(processingTimeout))) {
            return false;
        }
        try {
            repository.delete(existing);
            repository.flush();
            log.warn("Recovered abandoned idempotency claim operation={} key={} (PROCESSING older than {})",
                    operation, key, processingTimeout);
            return true;
        } catch (RuntimeException ex) {
            // A concurrent request took it over first — fall through to the
            // normal in-progress/replay resolution.
            log.debug("Stale claim already taken over: {}", ex.getMessage());
            return false;
        }
    }

    private <T> Result<T> resolveExisting(long userId, String operation, String key,
                                          String fingerprint, Class<T> responseType) {
        IdempotencyKey existing = repository
                .findByUserIdAndOperationAndIdempotencyKey(userId, operation, key)
                .orElseThrow(() -> new IllegalStateException("Idempotency row vanished after conflict"));

        if (existing.getExpiresAt().isBefore(Instant.now())) {
            // Expired claim: release it and let the caller retry cleanly.
            repository.delete(existing);
            repository.flush();
            meterRegistry.counter("opssphere.idempotency.expired").increment();
            throw ApiException.conflict("IDEMPOTENCY_EXPIRED",
                    "Idempotency-Key expired; retry without the key or wait for cleanup");
        }

        if (!existing.getRequestFingerprint().equals(fingerprint)) {
            meterRegistry.counter("opssphere.idempotency.conflicts", "type", "mismatch").increment();
            throw ApiException.conflict("IDEMPOTENCY_PAYLOAD_MISMATCH",
                    "Idempotency-Key was already used with a different request payload");
        }

        if (existing.getStatus() == IdempotencyStatus.PROCESSING) {
            meterRegistry.counter("opssphere.idempotency.conflicts", "type", "in_progress").increment();
            throw ApiException.conflict("IDEMPOTENCY_IN_PROGRESS",
                    "An identical request with this Idempotency-Key is still being processed");
        }

        meterRegistry.counter("opssphere.idempotency.replays").increment();
        log.debug("Replaying stored response for operation={} key={}", operation, key);
        T body = deserialize(existing.getResponseBody(), responseType);
        return new Result<>(existing.getResponseStatus(), body, true);
    }

    private void complete(long rowId, int status, String body) {
        transactionTemplate.executeWithoutResult(tx -> {
            IdempotencyKey row = repository.findById(rowId)
                    .orElseThrow(() -> new IllegalStateException("Idempotency row vanished"));
            row.complete(status, body);
            repository.save(row);
        });
    }

    private void release(long rowId) {
        try {
            transactionTemplate.executeWithoutResult(tx -> repository.deleteById(rowId));
        } catch (RuntimeException ex) {
            // Best effort: an orphaned PROCESSING row expires via cleanup.
            log.warn("Failed to release idempotency claim {}: {}", rowId, ex.getMessage());
        }
    }

    private String serialize(Object payload) {
        try {
            return mapper.writeValueAsString(payload);
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException("Cannot serialize idempotency payload", ex);
        }
    }

    private <T> T deserialize(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException("Cannot deserialize stored idempotent response", ex);
        }
    }

    /** Sweeps expired rows (called by {@link IdempotencyCleanupScheduler}). */
    public int purgeExpired() {
        java.util.List<IdempotencyKey> expired = repository.findByExpiresAtBefore(Instant.now());
        if (!expired.isEmpty()) {
            repository.deleteAll(expired);
            log.info("Purged {} expired idempotency keys", expired.size());
        }
        return expired.size();
    }
}
