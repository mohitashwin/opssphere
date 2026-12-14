-- Phase 6: persistent SLA breach events and reopen-cycle tracking.
--
-- One breach row per (incident, cycle): the UNIQUE constraint is the
-- database-level idempotency guarantee used by both the scheduler and the
-- synchronous late-resolution write (ON CONFLICT DO NOTHING).

ALTER TABLE incidents ADD COLUMN sla_cycle INT NOT NULL DEFAULT 1;

CREATE TABLE sla_breaches (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    incident_id BIGINT        NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
    cycle       INT           NOT NULL,
    breach_kind VARCHAR(20)   NOT NULL,
    detected_at TIMESTAMPTZ   NOT NULL,
    deadline_at TIMESTAMPTZ   NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_sla_breach_cycle UNIQUE (incident_id, cycle),
    CONSTRAINT ck_sla_breach_kind CHECK (breach_kind IN ('OVERDUE_ACTIVE', 'RESOLVED_LATE'))
);

CREATE INDEX idx_sla_breach_detected ON sla_breaches (detected_at DESC);
CREATE INDEX idx_sla_breach_incident ON sla_breaches (incident_id, cycle);
