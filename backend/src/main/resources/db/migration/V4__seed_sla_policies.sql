-- Default SLA policies, one target per priority (docs/REQUIREMENTS.md FR-S1)
-- 4h CRITICAL, 8h HIGH, 24h MEDIUM, 72h LOW (calendar hours)

INSERT INTO sla_policies (priority, resolution_minutes) VALUES
    ('CRITICAL', 240),
    ('HIGH',     480),
    ('MEDIUM',   1440),
    ('LOW',      4320);
