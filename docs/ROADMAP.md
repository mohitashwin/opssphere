# OpsSphere — Delivery Roadmap

Version 1.0 — Phase 1 deliverable
Rule: one phase at a time; a phase is complete only when its acceptance criteria pass with **actual** build/test output. Never skip the verification step.

## Phase 1 — Environment, requirements, architecture ✅ (this document)

| Task | Status |
|---|---|
| Inspect tools (Java, Maven, Node, Git, Docker, gh, PG) | ✅ done — report in closeout |
| Verify Spring Boot version against official docs | ✅ Spring Boot 4.2.0 |
| Install approved tools (JDK 21, PG 17, gh) | ✅ done |
| Write REQUIREMENTS / ARCHITECTURE / DATABASE_DESIGN / ROADMAP | ✅ done |

**Acceptance criteria:** four docs exist in `docs/`; versions verified and reported; no code written; no GitHub publishing.

## Phase 2 — Project initialization and database design

Tasks:

1. `git init` in `opssphere/`, write `.gitignore` (Java, Node, env, IDE, OS), `LICENSE` choice confirmed with user, initial commit.
2. Scaffold backend with Spring Initializr (Boot 4.2.0, Java 21, webmvc, validation, data-jpa, security, flyway, postgresql, actuator, springdoc, test) + Maven Wrapper.
3. Configure `application-dev.yml` (env-var driven DB credentials, `ddl-auto: none`), `.env.example` (documented, no real secrets).
4. Implement `V1__init_schema.sql` … `V5__seed_demo_users.sql` per DATABASE_DESIGN.md; app boots and Flyway migrates a fresh database.
5. Hello-world health endpoint: `GET /actuator/health` → UP.
6. Scaffold frontend (`npm.cmd create vite` react-ts), Tailwind 4 via `@tailwindcss/vite`, ESLint, Vitest smoke test, dev proxy to 8080.

**Acceptance criteria:**

- `./mvnw verify` compiles and all (initial) tests pass — actual output reported.
- `npm.cmd run build` and `npm.cmd test` pass — actual output reported.
- Fresh DB reaches `flyway_schema_history` state = success; tables match DATABASE_DESIGN.md.
- `git log` shows meaningful commits; `git status` clean; no secrets in repo.

**Tests introduced:** Flyway migration test (context loads + table existence), frontend render smoke test.

## Phase 3 — Authentication and role-based authorization

Tasks:

1. User/Role entities + repositories; `UserDetailsService` loading roles.
2. Security config (SecurityFilterChain, lambda DSL, JWT filter, CSRF/CORS decisions per ADR-002).
3. Endpoints: `POST /api/auth/login`, `/refresh`, `/logout`, `GET /api/auth/me`.
4. Password hashing (BCrypt 12); access JWT (15 min) + rotating refresh cookie (7 d, hashed at rest, reuse detection).
5. Seed validation: demo admin/engineer/employee can log in.
6. Global exception handler + error contract (ARCHITECTURE §7).
7. ADMIN user-management endpoints (create/enable/role change) with server-side authz.

**Acceptance criteria:**

- Unit tests: password encoder, JWT generate/parse/expire, refresh rotation + reuse revocation.
- API tests (MockMvc): wrong password → 401; no token → 401; EMPLOYEE calling admin endpoint → 403; token tampering → 401.
- No plaintext password anywhere in code, logs or responses.
- Frontend: login page stores token in memory, `/me` hydrates user, logout works.

**Tests:** authentication success/failure, authorization matrix smoke (all three roles × protected endpoints), validation errors → 400.

## Phase 4 — Incident management backend and APIs

Tasks:

1. Entities: Incident, Category, Comment, IncidentHistory + repositories with specifications (search/filter/sort/paginate).
2. Ticket number generator (INC-YYYYMMDD-NNNN) with unique-constraint safety.
3. CRUD endpoints scoped by role (visibility rules R2/R3), DTO mapping both directions.
4. Workflow engine: transition table T1–T7 (REQUIREMENTS §5), 409 on invalid, actor checks, optimistic locking.
5. Comments + troubleshooting notes with visibility rules; history writes on every transition.
6. Assignment/unassignment endpoints (ADMIN only).
7. Input validation on all request DTOs.

**Acceptance criteria:**

- Unit tests: every legal transition T1–T7; representative illegal transitions (≥ 6 cases) → `INVALID_TRANSITION`; actor-permission denials; ticket-number uniqueness under concurrency (sequential check acceptable in unit test).
- API tests: EMPLOYEE cannot read another reporter's incident (404/403 — IDOR test); ENGINEER cannot read unassigned incident; pagination contract honored (page metadata correctness); validation → 400 with `fieldErrors`.
- `./mvnw verify` green — actual output reported.

## Phase 5 — Frontend dashboard and ticket management

Tasks:

1. App shell: sidebar nav (role-aware), topbar, mobile drawer, auth guard routes.
2. Login page; session bootstrap; 401→refresh→retry interceptor.
3. Ticket list: table with search/filter/sort/pagination, status/priority badges, loading/empty/error states.
4. Ticket detail: fields, SLA countdown, comments, history timeline, action buttons gated by transition map (server remains authority).
5. Create-ticket form with validation; "My tickets" view for employees.
6. Confirm dialog for destructive/irreversible actions (close, delete-user in admin).
7. Component tests for key pieces.

**Acceptance criteria:**

- `npm.cmd run build` passes type-check (`tsc -b`) — actual output.
- Vitest: render tests for StatusBadge, TicketRow, CreateForm validation, auth guard redirect; ≥ 8 meaningful component tests.
- Every visible button wired to a real action (no dead buttons).
- Manual script executed and reported: login as each role, create → assign → progress → resolve flow via UI.

## Phase 6 — SLA management, analytics and audit logs

Tasks:

1. SLA policy CRUD (ADMIN) + validation; deadline calculation service; overdue flagging in queries.
2. SLA countdown display (frontend util + detail/list).
3. Analytics endpoints: summary, trends, category distribution, engineer workload (JPQL aggregates) + dashboard page with charts (lightweight chart lib or SVG components — pick one, document it).
4. Audit event publishing wired for all actions in FR-L1; audit log viewer (ADMIN) with filters.
5. History/audit pagination.

**Acceptance criteria:**

- Unit tests: deadline math (creation → expected deadline; policy change does not mutate existing incidents; overdue boundary `now == deadline` not overdue, `now > deadline` overdue); **pause-on-reopen: deadline shifts by exactly the resolved duration (FR-S7)**; compliance-rate formula against a fixed fixture.
- API tests: analytics numbers computed from seeded fixture match hand-calculated expected values (proves no hardcoding); audit rows created for create/assign/status-change; audit endpoint forbidden for non-admin.
- Dashboard screenshot-ready; all metrics derive from DB.

## Phase 7 — Testing, debugging and security review

Tasks:

1. Backfill gaps: workflow edge cases, authz matrix completeness (role × endpoint table test), SLA boundaries, repository queries with realistic data volume (seed 1k+ rows).
2. Security review checklist: IDOR pass across all detail endpoints, mass-assignment (DTO vs entity), logging (no tokens/passwords), error messages, rate-limiting decision (document as limitation if not implemented), dependency vulnerabilities (`./mvnw dependency:check` / npm audit — report actual findings).
3. Fix all findings; re-run full suites.

**Acceptance criteria:**

- Backend and frontend suites green with real numbers reported (tests run, passed, failed).
- Security checklist document completed with pass/fail per item.
- `npm audit` and Maven dependency check results reported honestly (including "no findings").

## Phase 8 — Docker and GitHub Actions

Tasks:

1. Multi-stage `backend/Dockerfile` (build with Maven wrapper → JRE 21 runtime image), `frontend/Dockerfile` (node build → nginx or static served by Spring — follow ADR §8: static via Spring in prod compose).
2. `docker-compose.yml`: postgres (volume, healthcheck), backend (healthcheck → actuator), frontend/backend port wiring, `.env.example` aligned.
3. GitHub Actions workflow: checkout → setup Java 21 + Node 24 → `./mvnw verify` → `npm.cmd ci` + test + build → (optional) `docker build` smoke.
4. Documented commands: `docker compose up` brings the full stack.

**Acceptance criteria:**

- `docker compose config` valid; images build locally (requires Docker Desktop — install was deferred; if unavailable, builds validated in CI and clearly reported as such).
- CI workflow runs green on a branch push — achieved: run 49831470853 (2026-12-16), all four jobs; URL in `docs/DEPLOYMENT.md` §9.
- Health checks verified (`/actuator/health` inside network).

## Phase 9 — Documentation and screenshots

Tasks:

1. README.md with: overview, business problem, features, stack, Mermaid architecture + ER diagrams (reuse docs), directory tree, install/run instructions, API docs link (Swagger), screenshots, testing instructions, security notes, limitations, future work, acknowledgments.
2. CONTRIBUTING.md, ARCHITECTURE.md (root copy or link), INTERVIEW_PREP.md (30 Q&A — Phase 10 dependency), LICENSE (confirm choice with user).
3. Take real screenshots from the running app (login, dashboard, ticket detail with SLA, admin views).

**Acceptance criteria:** README instructions followed from a clean checkout work (verified steps listed); screenshots are actual captures; no placeholder sections.

## Phase 10 — GitHub publishing and interview preparation

Tasks:

1. Final secret scan (`git log -p | grep`-style review + gitleaks if available), personal-info review, `.gitignore` audit.
2. `gh auth login` (browser flow — user performs auth; never share credentials in chat), create `opssphere` repo with specified description, push with user's explicit approval.
3. Verify repo URL + CI results; tag first release if desired.
4. INTERVIEW_PREP.md: 30 project-specific Q&A across required topics; "how to describe your contributions + AI-assisted development" guidance; 5 hands-on modification exercises.

**Acceptance criteria:** public repo live at verified URL; CI green on default branch; interview doc complete; final project closeout report.

## Global Definition of Done (every phase)

1. Code compiles; tests run with **reported actual results** (no fabricated numbers).
2. New/changed files summarized; concepts explained beginner-friendly.
3. Practical exercise given for the learner.
4. Explicit "remaining work" list.
5. User approval received before starting the next phase.
