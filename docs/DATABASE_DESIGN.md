# OpsSphere — Database Design

Version 1.0 — Phase 1 deliverable
Database: PostgreSQL 17 · Migrations: Flyway · Access: Spring Data JPA

## 1. Entity Relationship Diagram

```mermaid
erDiagram
    users ||--o{ user_roles : "has"
    roles ||--o{ user_roles : "granted to"
    users ||--o{ incidents : "reports"
    users ||--o{ incidents : "is assigned"
    categories ||--o{ incidents : "classifies"
    sla_policies ||--o{ incidents : "deadline source"
    incidents ||--o{ comments : "discusses"
    incidents ||--o{ incident_history : "records"
    users ||--o{ comments : "writes"
    users ||--o{ incident_history : "performs"
    users ||--o{ audit_logs : "acts"
    users ||--o{ refresh_tokens : "owns"
    incidents ||--o{ audit_logs : "referenced by"

    users {
        bigint id PK
        varchar email UK "lowercased login"
        varchar password_hash "bcrypt"
        varchar first_name
        varchar last_name
        boolean enabled
        timestamptz created_at
        timestamptz updated_at
    }

    roles {
        bigint id PK
        varchar name UK "ADMIN|ENGINEER|EMPLOYEE"
        varchar description
    }

    user_roles {
        bigint user_id PK_FK
        bigint role_id PK_FK
    }

    categories {
        bigint id PK
        varchar name UK
        varchar description
        boolean active
    }

    sla_policies {
        bigint id PK
        varchar priority UK "LOW|MEDIUM|HIGH|CRITICAL"
        int resolution_minutes
        boolean active
        timestamptz updated_at
    }

    incidents {
        bigint id PK
        varchar ticket_number UK "INC-YYYYMMDD-NNNN"
        varchar title "max 200"
        text description "max 5000"
        varchar status "OPEN..CLOSED"
        varchar priority "LOW..CRITICAL"
        bigint category_id FK
        bigint reporter_id FK
        bigint assignee_id FK "nullable"
        bigint sla_policy_id FK "snapshot"
        timestamptz original_sla_deadline "immutable, set at creation"
        timestamptz sla_deadline "effective; shifted on reopen"
        timestamptz resolved_at "nullable"
        timestamptz closed_at "nullable"
        timestamptz created_at
        timestamptz updated_at
        int version "optimistic lock"
    }

    comments {
        bigint id PK
        bigint incident_id FK
        bigint author_id FK
        text body "max 2000"
        varchar kind "NOTE|TROUBLESHOOTING"
        timestamptz created_at
    }

    incident_history {
        bigint id PK
        bigint incident_id FK
        bigint actor_id FK "nullable = SYSTEM"
        varchar action "CREATE|ASSIGN|STATUS_CHANGE|REOPEN|CLOSE"
        varchar from_status "nullable"
        varchar to_status "nullable"
        varchar details "human readable"
        timestamptz created_at
    }

    audit_logs {
        bigint id PK
        bigint actor_id FK "nullable = SYSTEM"
        varchar action "event type"
        varchar entity_type "INCIDENT|USER|SLA_POLICY|AUTH"
        bigint entity_id "nullable for auth events"
        varchar details
        varchar ip_address "nullable"
        timestamptz created_at
    }

    refresh_tokens {
        bigint id PK
        bigint user_id FK
        varchar token_hash UK "sha-256 of opaque token"
        timestamptz expires_at
        timestamptz revoked_at "nullable = active"
        timestamptz created_at
    }
```

## 2. Design Decisions

### 2.1 Keys and identity

- Surrogate `bigint` identity PKs everywhere — simple joins, index-friendly, no business meaning in keys.
- Natural/lookup keys kept unique where humans reference them: `users.email`, `roles.name`, `categories.name`, `sla_policies.priority`, `incidents.ticket_number`.
- `user_roles` uses a composite PK (`user_id`, `role_id`) — a pure association entity (junction table) with no attributes of its own.

### 2.2 Ticket number generation

Format: `INC-<YYYYMMDD>-<4-digit daily sequence>` (e.g. `INC-20261212-0007`).

- Implemented with a `POST`-time transaction: `SELECT count+1` guarded by a unique constraint on the whole string; retry on rare collision. Alternative (sequence table) is possible; the unique constraint is the correctness guarantee either way.
- The internal `id` PK stays separate so ticket numbers can never be re-pointed by data fixes.

### 2.3 Status and priority as strings

`VARCHAR` + CHECK constraints / JPA enums with `STRING` mapping (values `OPEN`, `ASSIGNED`, `IN_PROGRESS`, `RESOLVED`, `CLOSED` and `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`).

- **Why not PostgreSQL enums?** Changing a PG enum type requires a migration type alteration; a CHECK constraint is easier to evolve and reads clearly in `EXPLAIN`.
- CHECK constraints backstop the application-level workflow rules (defense in depth).

### 2.4 SLA snapshot semantics and pause-on-reopen

`incidents.sla_policy_id` + `original_sla_deadline` are written once at creation:

- `original_sla_deadline = created_at + sla_policies.resolution_minutes` for the incident's priority (immutable).
- If an ADMIN later changes the policy, existing incidents keep their original target (auditable via FK), new incidents pick up the new value. This is a deliberate, documented deviation from strict 3NF (incident → priority → policy would otherwise be transitive): the snapshot is historical fact, not derived data. Interview talking point.
- **Reopen (FR-S7, decision C):** `sla_deadline` is the *effective* deadline. While the incident sits in `RESOLVED`, the clock is frozen; on reopen: `sla_deadline += (now − resolved_at)` and `resolved_at` is cleared. Overdue checks and compliance always use `sla_deadline`; `original_sla_deadline` supports reporting on original vs effective targets.

### 2.5 Append-only history and audit

- `incident_history` = workflow-relevant changes (what the ticket did).
- `audit_logs` = security/admin-relevant actions (who touched the system).
- Both are insert-only from the application's perspective; no UPDATE/DELETE APIs exist. Retention/archival is a future concern, not v1.

### 2.6 Soft facts vs hard facts

- `resolved_at` / `closed_at` are nullable timestamps — current status lives in `status`; timestamps are set on transition. On reopen: `resolved_at = NULL` and `sla_deadline` is shifted per FR-S7 (`closed_at` likewise cleared on T7).

## 3. Normalization Analysis

| Normal form | How it is satisfied |
|---|---|
| **1NF** | All columns atomic: no comma-separated role lists (roles live in `user_roles`), no repeating comment groups (separate `comments` table), multi-valued dependencies eliminated. |
| **2NF** | Every table has a single-column PK (or full composite PK for `user_roles`); no non-key column depends on part of a key. |
| **3NF** | No transitive dependencies of non-key attributes on the key: user's role names are not repeated on users; category name/description are not repeated on incidents; SLA minutes live in `sla_policies`, referenced by FK. **Documented exception:** `incidents.sla_policy_id` + `sla_deadline` snapshot (§2.4) — intentional historical record, justified by auditability. |

## 4. Constraints

| Constraint | Table | Definition |
|---|---|---|
| `uk_users_email` | users | UNIQUE (lower(email)) — enforced by storing email lowercased + UNIQUE |
| `ck_incidents_status` | incidents | status IN ('OPEN','ASSIGNED','IN_PROGRESS','RESOLVED','CLOSED') |
| `ck_incidents_priority` | incidents | priority IN ('LOW','MEDIUM','HIGH','CRITICAL') |
| `uk_ticket_number` | incidents | UNIQUE ticket_number |
| `ck_comments_kind` | comments | kind IN ('NOTE','TROUBLESHOOTING') |
| FK all child→parent | * | ON DELETE RESTRICT (except `user_roles` ON DELETE CASCADE for role removal) |
| `ck_sla_priority` | sla_policies | priority IN (4 values) |
| NOT NULLs | * | status, priority, reporter_id, category_id, sla_deadline, created_at, etc. |

## 5. Indexes

| Table | Index | Why |
|---|---|---|
| incidents | `uk_ticket_number` (unique) | lookup by ticket |
| incidents | `(status, priority)` | list filters + dashboard counts |
| incidents | `(assignee_id, status)` | engineer's board |
| incidents | `(reporter_id, status)` | "my tickets" |
| incidents | `sla_deadline` | overdue scanning |
| incidents | `created_at DESC` | default sort + trends |
| comments | `(incident_id, created_at)` | detail page thread |
| incident_history | `(incident_id, created_at)` | detail page timeline |
| audit_logs | `created_at DESC` | admin log browsing |
| audit_logs | `(entity_type, entity_id)` | entity drill-down |
| audit_logs | `(actor_id, created_at)` | actor filter |
| refresh_tokens | `token_hash` unique | refresh lookup |
| user_roles | PK (user_id, role_id) | authz loading |

Rule: every query path used by a list endpoint gets an index; no table is scanned unfiltered in the app's hot paths.

## 6. Flyway Migration Plan

| File | Contents |
|---|---|
| `V1__init_schema.sql` | all tables above, constraints, indexes |
| `V2__seed_rbac.sql` | roles (ADMIN, ENGINEER, EMPLOYEE) |
| `V3__seed_categories.sql` | 6 categories |
| `V4__seed_sla_policies.sql` | 4 priority policies (4h/8h/24h/72h) |
| `V5__seed_demo_users.sql` | synthetic users per role (passwords from env/seed pattern, bcrypt hashes only) |

- Naming convention `V<version>__<description>.sql` (double underscore).
- Migrations are immutable once committed — changes ship as new `V(n+1)` files.
- Dev/demo data lives in migrations because the app needs roles/categories/policies to function; user passwords are generated from a documented dev-only seed (never a production credential).

## 7. Relationship Summary (for the README ER section)

- `users N:M roles` via `user_roles` (RBAC).
- `users 1:N incidents` twice: `reporter_id` (mandatory) and `assignee_id` (optional) — one table, two FKs, avoids a separate "assignment" table because assignment has no attributes beyond who/when (when lives in `incident_history`).
- `categories 1:N incidents`, `sla_policies 1:N incidents` (snapshot FK).
- `incidents 1:N comments`, `incidents 1:N incident_history`.
- `users 1:N audit_logs`, `users 1:N refresh_tokens`.
