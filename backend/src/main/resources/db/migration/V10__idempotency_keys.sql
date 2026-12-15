-- Phase 7: server-side request idempotency for incident creation.
-- One row per (user, operation, key). The unique constraint is the arbiter
-- for concurrent identical requests: exactly one insert wins, the loser
-- reads the winner's row (replay / mismatch / in-progress).

CREATE TABLE idempotency_keys (
    id                 BIGSERIAL PRIMARY KEY,
    user_id            BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    operation          VARCHAR(50) NOT NULL,
    idempotency_key    VARCHAR(100) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    status             VARCHAR(20) NOT NULL,
    response_status    INTEGER,
    response_body      TEXT,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_idempotency_scope UNIQUE (user_id, operation, idempotency_key),
    CONSTRAINT ck_idempotency_status CHECK (status IN ('PROCESSING', 'COMPLETED'))
);

-- Expiration sweeps (cleanup scheduler) read by expires_at.
CREATE INDEX idx_idempotency_expires_at ON idempotency_keys (expires_at);
