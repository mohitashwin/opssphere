-- Track last successful login for admin visibility (Phase 3)

ALTER TABLE users ADD COLUMN last_login_at TIMESTAMPTZ;
