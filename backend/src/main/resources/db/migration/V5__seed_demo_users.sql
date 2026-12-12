-- Synthetic demo users for local development ONLY (docs/NFR-7).
-- All three accounts share the dev password below; the hash is BCrypt cost 12.
-- Password: DevPass!2026   (documented local seed credential — never a production secret)
-- Verify/rotate with BCryptPasswordEncoder; hashes are one-way, plaintext is not stored.

INSERT INTO users (email, password_hash, first_name, last_name) VALUES
    ('admin@opssphere.local',    '$2a$12$GaYB4dWERi6cjxeJ8rcCJexqbi3x2bz5lHRDyhR66oDZmOLLa.BWS', 'Ada',  'Admin'),
    ('engineer1@opssphere.local','$2a$12$GaYB4dWERi6cjxeJ8rcCJexqbi3x2bz5lHRDyhR66oDZmOLLa.BWS', 'Eddie','Engineer'),
    ('employee1@opssphere.local','$2a$12$GaYB4dWERi6cjxeJ8rcCJexqbi3x2bz5lHRDyhR66oDZmOLLa.BWS', 'Emma', 'Employee');

INSERT INTO user_roles (user_id, role_id)
SELECT u.id, r.id
FROM users u
JOIN roles r ON r.name = CASE u.email
    WHEN 'admin@opssphere.local'     THEN 'ADMIN'
    WHEN 'engineer1@opssphere.local' THEN 'ENGINEER'
    WHEN 'employee1@opssphere.local' THEN 'EMPLOYEE'
END;
