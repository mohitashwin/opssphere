package com.opssphere.idempotency;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Daily sweep of expired idempotency keys (Phase 7). */
@Component
public class IdempotencyCleanupScheduler {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupScheduler.class);

    private final IdempotencyService idempotencyService;

    public IdempotencyCleanupScheduler(IdempotencyService idempotencyService) {
        this.idempotencyService = idempotencyService;
    }

    @Scheduled(cron = "0 33 4 * * ?", zone = "UTC")
    public void purgeExpiredKeys() {
        try {
            idempotencyService.purgeExpired();
        } catch (RuntimeException ex) {
            log.error("Idempotency key cleanup failed: {}", ex.getMessage(), ex);
        }
    }
}
