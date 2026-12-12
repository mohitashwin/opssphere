-- RBAC roles (docs/REQUIREMENTS.md §2)

INSERT INTO roles (name, description) VALUES
    ('ADMIN',    'Manages users, SLA policies, assignments, analytics and audit logs'),
    ('ENGINEER', 'Works assigned incidents: progress, notes, resolution'),
    ('EMPLOYEE', 'Reports incidents and tracks own tickets');
