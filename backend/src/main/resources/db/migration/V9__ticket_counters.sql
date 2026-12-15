-- Phase 7: atomic, database-backed ticket number generation.
-- Replaces the count-based generator (race-prone under concurrency and
-- sensitive to deleted rows). One row per UTC day; the sequence only ever
-- increments, so deletions can never cause reuse or collisions.

CREATE TABLE ticket_counters (
    day       DATE PRIMARY KEY,
    next_seq  INTEGER NOT NULL
);

-- Existing ticket numbers are untouched: the counter starts at 1 for each
-- new day and only claims numbers for future inserts. Historic days keep
-- their numbers because no further inserts target them (the generator only
-- ever upserts the current UTC day).
