# OpsSphere

[![CI](https://github.com/mohitashwin/opssphere/actions/workflows/ci.yml/badge.svg)](https://github.com/mohitashwin/opssphere/actions/workflows/ci.yml)

Internal IT incident management: employees report issues, engineers resolve
them under defined SLA targets, and administrators assign work, configure
SLAs, audit every action and analyze operational health — replacing the
email-and-spreadsheet chaos described in
[docs/REQUIREMENTS.md](docs/REQUIREMENTS.md).

![Admin dashboard](docs/screenshots/02-dashboard-admin.png)

## Business problem

Mid-size organizations handle internal IT support through email,
spreadsheets or ad-hoc chat messages. That causes lost tickets, no
ownership, missed resolution deadlines, no audit trail and no visibility
into recurring problems. OpsSphere replaces that with a single system:

- **Employees** report incidents and track their own tickets.
- **Engineers** work assigned incidents through a typed workflow with
  internal troubleshooting notes and SLA countdowns.
- **Administrators** manage users and roles, configure SLA policies per
  priority, review append-only audit logs and monitor analytics.

## Features

- **Role-based access control** — ADMIN / ENGINEER / EMPLOYEE, enforced
  server-side on every request (the UI only mirrors it).
- **Typed incident workflow** — `OPEN → ASSIGNED → IN_PROGRESS → RESOLVED →
  CLOSED`, plus assign/unassign and a reopen window for employees;
  invalid transitions return `409 INVALID_TRANSITION`.
- **SLA engine** — per-priority resolution targets snapshotted at creation,
  live countdowns on tickets, freeze while resolved, shift on reopen.
- **Audit trail** — every meaningful action written to `audit_logs` in the
  same transaction as the change (domain events), ADMIN-queryable.
- **Analytics** — KPI dashboard (open/overdue/resolution times), status and
  priority breakdowns, engineer workload.
- **Authentication** — JWT access tokens (in-memory only) + rotating
  httpOnly refresh cookies with reuse detection, BCrypt passwords, login
  rate limiting.
- **Operations** — Flyway migrations, actuator health/metrics, Prometheus
  scrape endpoint behind a token, Docker Compose stack, GitHub Actions CI,
  OWASP dependency-check gate.

## Screenshots

Real captures from the running application (browser smoke run against the
containerized stack, `docs/screenshots/`):

| | |
| --- | --- |
| ![Login](docs/screenshots/01-login.png) | ![Incident detail with SLA](docs/screenshots/03-incident-detail.png) |
| *Login* | *Incident detail with SLA countdown* |
| ![Admin users](docs/screenshots/07-admin-users.png) | ![Admin SLA policies](docs/screenshots/12-admin-sla.png) |
| *User administration* | *SLA policy management* |
| ![Audit log](docs/screenshots/13-admin-audit.png) | ![Dark theme dashboard](docs/screenshots/08-dashboard-dark.png) |
| *Append-only audit log* | *Dark theme* |

More in [`docs/screenshots/`](docs/screenshots/) (filtered lists, employee
views, mobile layout, assign/resolve dialogs).

## Stack

| Layer | Technology |
| --- | --- |
| Backend | Java 21 (Temurin), Spring Boot 4.2.0, Spring Security 7, Spring Data JPA |
| Database | PostgreSQL 17, Flyway migrations, `ddl-auto=none` |
| API docs | springdoc-openapi 3.2.1 (Swagger UI + `/v3/api-docs`) |
| Frontend | React 19, TypeScript, Vite 8, Tailwind CSS 4, TanStack Query, Vitest |
| Containers | Multi-stage Docker builds, nginx same-origin proxy, Docker Compose |
| Observability | Spring Actuator + Prometheus (token-protected scrape) |
| CI / security | GitHub Actions, OWASP dependency-check (NVD), oxlint |

## Architecture

One deployable backend (modular monolith) and one frontend SPA; the
containerized production shape serves the SPA from nginx and proxies
`/api/` to the backend on a private network — only the UI port (8088) is
published.

```mermaid
flowchart TB
    subgraph Client
        BROWSER[Browser: React SPA served as static files in prod / Vite dev server in dev]
    end

    subgraph Backend["Backend (single Spring Boot process)"]
        CTRL[Controllers<br/>REST DTOs · validation · HTTP mapping]
        SEC[Security layer<br/>JWT filter · SecurityFilterChain · method authz]
        SVC[Services<br/>business rules · workflow · SLA · transactions]
        REPO[Repositories<br/>Spring Data JPA · queries]
        EVT[Domain events<br/>ApplicationEvent → audit listener]
    end

    subgraph Data
        PG[(PostgreSQL 17<br/>Flyway migrations)]
    end

    subgraph Ops
        SWAGGER[Swagger UI / OpenAPI]
        ACT[Actuator health]
    end

    BROWSER -->|HTTPS JSON + Bearer token| SEC
    SEC --> CTRL
    CTRL --> SVC
    SVC --> REPO
    SVC --> EVT
    EVT --> SVC
    REPO --> PG
    CTRL -.-> SWAGGER
    SEC -.-> ACT
```

Full rationale, layer rules, package structure, authentication sequence
diagram, error contract and the seven ADRs (Boot 4 choice, JWT design,
modular monolith, Flyway, pagination, audit events, polling vs SSE):
**[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)** (also linked from the
root [ARCHITECTURE.md](ARCHITECTURE.md)).

## Data model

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

Schema decisions (ticket-number generation, SLA snapshot semantics,
append-only history/audit): **[docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md)**.

## Repository layout

```text
├── backend/                  # Spring Boot application
│   ├── src/main/java/com/opssphere/
│   │   ├── config/ security/ auth/ common/ user/
│   │   ├── incident/ sla/ analytics/ audit/
│   │   └── idempotency/
│   ├── src/main/resources/db/migration/   # Flyway V1..V11
│   └── src/test/java/...                 # 166 tests
├── frontend/                 # React SPA (Vite, TypeScript)
│   ├── src/pages|components|layouts|hooks|services|types|utils/
│   ├── scripts/browser-smoke.mjs          # Playwright-free Edge smoke
│   └── nginx.conf                         # container: SPA + /api proxy
├── docs/                     # architecture, requirements, DB design,
│   │                         # security review, deployment, screenshots
├── deploy/prometheus/        # scrape config + token example
├── .github/workflows/ci.yml  # backend · frontend · container · OWASP jobs
├── docker-compose.yml        # dev stack (db, backend, frontend:8088)
├── docker-compose.prod.yml   # production posture (mandatory secrets)
├── docker-compose.monitoring.yml  # + Prometheus on :9090
├── ARCHITECTURE.md CONTRIBUTING.md LICENSE
└── .env.example              # environment template (copy to .env)
```

### Documentation map

| Doc | What it answers |
| --- | --- |
| [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) | functional scope, roles, acceptance criteria |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | layers, auth sequence, lifecycle/idempotency/SLA/CI diagrams, ADRs |
| [docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md) | ER diagram, constraints, indexes, Flyway V1–V11, concurrency locks |
| [docs/API.md](docs/API.md) | endpoints, examples, error codes, idempotency contract |
| [docs/SECURITY_REVIEW.md](docs/SECURITY_REVIEW.md) | OWASP checklist, CVE findings, container hardening |
| [docs/ENGINEERING_CASE_STUDIES.md](docs/ENGINEERING_CASE_STUDIES.md) | 8 deep dives: problem → solution → code → evidence → trade-offs |
| [docs/PROJECT_WALKTHROUGH.md](docs/PROJECT_WALKTHROUGH.md) | 30-second pitch, 2-minute recruiter demo, 5-minute technical demo |
| [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) | Docker/prod/monitoring runbook, troubleshooting (incl. 502 root cause) |
| [docs/RESUME_POINTS.md](docs/RESUME_POINTS.md) | ATS bullets, skills inventory, interview soundbites (honest claims only) |
| [docs/INTERVIEW_PREP.md](docs/INTERVIEW_PREP.md) | 35 project Q&A across 15 topics with source references and follow-ups |
| [docs/INTERVIEW_EXERCISES.md](docs/INTERVIEW_EXERCISES.md) | 10 hands-on exercises (solutions kept separate) |
| [docs/ROADMAP.md](docs/ROADMAP.md) | phase-by-phase plan and Definition of Done |
| [CONTRIBUTING.md](CONTRIBUTING.md) | how to run checks before opening a change |

## Quick start

### Option A — Docker (recommended)

Prerequisites: Docker Desktop only (Maven, PostgreSQL and nginx all run in
containers). From a clean checkout:

```powershell
git clone <repo-url> opssphere
cd opssphere
docker compose up --build -d          # add demo data first if you want it:
# $env:OPSSPHERE_DEMO_DATA_ENABLED = "true"   (then re-run up)
```

Open **http://localhost:8088** and sign in with a demo account
(synthetic fixtures, safe to commit):

| Email | Role |
| --- | --- |
| `admin@opssphere.local` | ADMIN |
| `engineer1@opssphere.local` | ENGINEER |
| `employee1@opssphere.local` | EMPLOYEE |

Password for all three: `DevPass!2026`

Day-2 operations, production posture, monitoring overlay and backup/restore:
**[docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)**.

### Option B — Local development (hot reload)

Prerequisites: JDK 21, Node 24, PostgreSQL 17.

```powershell
# 1. Database (once)
psql -U postgres -c "CREATE ROLE opssphere_app LOGIN PASSWORD 'your_local_password';"
psql -U postgres -c "CREATE DATABASE opssphere OWNER opssphere_app;"

# 2. Configuration
Copy-Item .env.example .env           # set OPSSPHERE_DB_PASSWORD (+ JWT secret)

# 3. Backend (Flyway migrates on boot; port 8080)
cd backend
.\mvnw.cmd spring-boot:run

# 4. Frontend (separate shell; Vite proxies /api to :8080)
cd frontend
npm ci
npm run dev                           # http://localhost:5173
```

Swagger UI (local dev only): <http://localhost:8080/swagger-ui.html>
— the container stack deliberately does not publish it.

## API documentation

| Environment | URL |
| --- | --- |
| Local dev backend | <http://localhost:8080/swagger-ui.html> (OpenAPI JSON: `/v3/api-docs`) |
| Container stack | not exposed (single published port = the UI on 8088; disable with `OPSSPHERE_API_DOCS_ENABLED=false`, forced off by the prod overlay) |

Contract highlights: server-side pagination (`page`/`size`/`sort` envelope),
structured error body (`code` + `message` + `fieldErrors`), idempotency
keys on `POST /api/incidents`, correlation ID echo via `X-Request-Id`.

Full endpoint inventory, request/response examples, the complete error-code
table and idempotency semantics: **[docs/API.md](docs/API.md)**.

## Testing

> **Prerequisite:** backend tests read the repo-root `.env`
> (`spring.config.import=optional:file:../.env`) for the database password
> and JWT secret — complete Option B step 2 first, or export
> `OPSSPHERE_DB_*` / `OPSSPHERE_JWT_SECRET` the way CI does. The Docker
> path (Option A) needs no `.env` (compose supplies dev defaults).

```powershell
# Backend — unit + slice + MockMvc (166 tests)
cd backend; .\mvnw.cmd test

# Frontend — lint + vitest (72 tests)
cd frontend; npm run lint; npm test

# Browser smoke against the running container (23 checks; screenshots refresh)
cd frontend; $env:SMOKE_BASE = "http://localhost:8088"; node scripts\browser-smoke.mjs

# Dependency vulnerability scan (OWASP dependency-check)
cd backend; .\mvnw.cmd org.owasp:dependency-check-maven:12.1.8:check `
  -DfailBuildOnCVSS=10 -Dformats=JSON,HTML -DautoUpdate=false `
  -DsuppressionFile=dependency-check-suppressions.xml
```

CI (`.github/workflows/ci.yml`) runs the same four jobs — backend tests
against a PostgreSQL service, frontend lint/test/build, compose
config+build+boot smoke, and the OWASP gate — on every push. All four
jobs passed on GitHub: run
[49831470853](https://github.com/mohitashwin/opssphere/actions/runs/49831470853)
(2026-12-16).

Verified results at the Phase 9 closeout: backend **166/166**, frontend
**72/72** + lint 0, browser smoke **23/23**, OWASP exit 0 (two
DOMPurify CVEs inside swagger-ui suppressed with justification —
see `docs/DEPLOYMENT.md` §10).

## Security notes

- **Enforcement is server-side**: every endpoint checks the JWT + role
  matrix; UI hiding is convenience only.
- **Tokens**: access JWT lives in memory only (never localStorage);
  refresh tokens are httpOnly + SameSite=Strict cookies, rotated on every
  use, reuse revokes the family.
- **Secrets** never enter Git (`.env`, scrape token gitignored; templates
  committed). The prod overlay refuses to start without real secrets.
- **Containers**: only nginx (8088) publishes a port; db/backend are
  network-internal; actuator is not proxied; Prometheus scrape needs a
  file token.
- Full review, checklist results and honest limitations:
  **[docs/SECURITY_REVIEW.md](docs/SECURITY_REVIEW.md)**;
  production posture in **[docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)** §7.

## Known limitations

- Access tokens are stateless — revoking one before its 15-minute expiry
  is not possible (refresh revocation stops new issuance).
- A crash between the business commit and the idempotency replay-write
  blocks retries with 409 until the stale-claim timeout (default 300 s);
  after that recovery a retry re-executes and **can create a duplicate
  incident** — exactly-once would require an outbox (documented in
  `docs/ENGINEERING_CASE_STUDIES.md` §2).
- Live data refreshes by polling (up to 30 s staleness) — fetch-based SSE
  is a documented future option (ADR-007).
- Two swagger-ui DOMPurify CVEs are suppressed with an explicit removal
  condition (no upstream fix yet).
- CI is written but cannot run until the repo is published (Phase 10).

## Future work

- Publish the repository and confirm CI green (Phase 10).
- Interview-prep Q&A and hands-on modification exercises (Phase 10).
- Fetch-based SSE for sub-second updates if multi-instance scale needs it.
- Optional Grafana dashboards on the Prometheus overlay.

## Acknowledgments

Built on the Spring Boot, React, PostgreSQL, Vite and nginx ecosystems,
with OWASP dependency-check for supply-chain scanning. Developed with
AI-assisted tooling under a human-in-the-loop workflow: every phase was
specified, implemented, verified with real test runs and approved before
the next phase started (see [docs/ROADMAP.md](docs/ROADMAP.md)).

## License

[MIT](LICENSE)
