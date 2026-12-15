-- Phase 8 reliability: backfill ticket_counters from tickets that already
-- exist (databases restored from a pre-V9 backup, or any environment where
-- incidents were inserted before the counter table existed). Without this,
-- a UTC day that has tickets but no counter row would restart at 0001 and
-- collide with the unique constraint on incidents.ticket_number.
--
-- Demo tickets (INC-DEMO-*) do not match the numeric pattern and are
-- skipped. ON CONFLICT never lowers an existing counter (GREATEST).

INSERT INTO ticket_counters (day, next_seq)
SELECT d.day, max(d.seq)
FROM (
    SELECT to_date(substr(ticket_number, 5, 8), 'YYYYMMDD') AS day,
           substr(ticket_number, 14, 4)::int AS seq
    FROM incidents
    WHERE ticket_number ~ '^INC-[0-9]{8}-[0-9]{4}$'
) d
GROUP BY d.day
ON CONFLICT (day) DO UPDATE SET next_seq = GREATEST(ticket_counters.next_seq, EXCLUDED.next_seq);
