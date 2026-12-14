-- Phase 6: audit records must survive user deletion (append-only log,
-- FR-L3). Actor becomes NULL instead of blocking the user DELETE; the
-- audit row itself is never modified or removed.
ALTER TABLE audit_logs DROP CONSTRAINT audit_logs_actor_id_fkey;
ALTER TABLE audit_logs
    ADD CONSTRAINT audit_logs_actor_id_fkey
    FOREIGN KEY (actor_id) REFERENCES users (id) ON DELETE SET NULL;
