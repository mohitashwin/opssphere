package com.opssphere.idempotency;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, Long> {

    Optional<IdempotencyKey> findByUserIdAndOperationAndIdempotencyKey(
            Long userId, String operation, String idempotencyKey);

    List<IdempotencyKey> findByExpiresAtBefore(Instant instant);
}
