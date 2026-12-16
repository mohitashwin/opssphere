# OpsSphere — Architecture

Version 1.0 — Phase 1 deliverable
Companion to `REQUIREMENTS.md` and `DATABASE_DESIGN.md`

## 1. Style: Layered Modular Monolith

One deployable backend (Spring Boot) and one frontend SPA (React), each with clear internal boundaries. Modules are package-level with narrow public surfaces (service interfaces), not separate processes. This gives microservice-like clarity without distributed-system cost — the right tradeoff for a product of this size and a team of one (see ADR-003).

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

Layer rules:

1. Controllers parse/validate HTTP, map DTOs, and call exactly one service. No business logic in controllers.
2. Services own transactions (`@Transactional`), workflow rules, SLA math and authorization decisions that need data (e.g. "is this my incident?").
3. Repositories only query; no business rules.
4. Entities never leak to the HTTP layer — DTOs in/out (avoids lazy-loading surprises and over-exposure).
5. Cross-cutting: global exception handler translates exceptions to structured error JSON; audit listener consumes domain events.

## 2. Package Structure (backend)

```text
com.opssphere
├── config/            # OpenAPI, CORS, async, constants
├── security/          # SecurityFilterChain, JWT filter, UserDetails service
├── auth/              # login/refresh/logout/me endpoints + tokens
├── common/
│   ├── exception/     # ApiError, GlobalExceptionHandler, business exceptions
│   ├── dto/           # PageResponse, ErrorResponse
│   └── validation/    # shared validators
├── user/              # users, roles (ADMIN management)
├── incident/          # incidents, comments, history, workflow engine
├── sla/               # policies, deadline calculation
├── analytics/         # aggregate queries
└── audit/             # audit entity, event listener, admin query API
```

Each feature module follows: `controller / service / repository / entity / dto` (where applicable).

## 3. Package Structure (frontend)

```text
src/
├── pages/            # route-level screens (Login, Dashboard, TicketList, TicketDetail, Admin*)
├── components/       # reusable UI (Table, StatusBadge, ConfirmDialog, FormField…)
├── layouts/          # AppShell: sidebar + topbar + outlet; AuthLayout
├── hooks/            # useAuth, useTickets, usePagination, useToast
├── services/         # api client (fetch wrapper + auth), resource modules
├── types/            # TypeScript interfaces mirroring API DTOs
├── utils/            # date/SLA formatting, status transitions map, constants
└── test/             # vitest setup + component tests
```

## 4. Authentication Flow

```mermaid
sequenceDiagram
    participant U as Browser (React)
    participant API as Auth API
    participant SEC as Security filter
    participant DB as PostgreSQL

    U->>API: POST /api/auth/login {email, password}
    API->>DB: verify BCrypt hash
    API-->>U: 200 {accessToken, user} + Set-Cookie refreshToken (httpOnly, SameSite=Strict)
    U->>U: keep access token in memory (not localStorage)
    loop each request
        U->>API: Authorization: Bearer <accessToken>
        API->>SEC: validate JWT signature/expiry, load roles
        SEC->>API: proceed or 401
    end
    U->>API: POST /api/auth/refresh (cookie auto-sent)
    API->>DB: validate + rotate refresh token (old one revoked)
    API-->>U: new accessToken (+ new cookie)
    Note over U,DB: Reuse of an already-rotated token → revoke family → 401 → re-login
    U->>API: POST /api/auth/logout
    API->>DB: revoke refresh token
    API-->>U: 204
```

Rationale: access tokens live only in memory (XSS cannot persist them), refresh tokens are httpOnly cookies (JS cannot read them) with rotation (theft is detectable). CSRF risk on refresh/logout endpoints is mitigated by SameSite=Strict cookies plus a custom header requirement on state-changing calls — documented in ADR-002.

## 5. Technology Version Matrix (verified 2026-12-12)

| Component | Version | Source of truth |
|---|---|---|
| Java (Temurin) | 21.0.13.1+2 LTS | installed, `java -version` |
| Spring Boot | **4.2.0** (current stable) | spring.io/projects/spring-boot |
| Spring Security | 7.2.x (managed by Boot) | Boot dependency management |
| springdoc-openapi | 3.2.1 (Boot 4.2 line) | springdoc compatibility matrix |
| PostgreSQL | 17.12 server, driver 42.7.x managed | `psql --version` |
| Flyway | via `spring-boot-starter-flyway` + `flyway-database-postgresql` | Boot 4 module split |
| Maven | Wrapper (`mvnw`) only — no global install | CI-compatible |
| Node.js | 24.18.0 (installed) | `node -v` |
| React / Vite / Tailwind | 19.x / 8.x / 4.x (CSS-first, `@tailwindcss/vite`) | create-vite + Tailwind docs |
| Vitest / Testing Library | 5.x / latest | Vite ecosystem |

Spring Boot 4 specifics that shape the code (see ADR-001):

- Starters renamed: `spring-boot-starter-webmvc` (was `-web`), Flyway got its own starter.
- Spring Security 7: lambda DSL only — `authorizeHttpRequests(auth -> …)`, no `.and()`; CSRF is **on by default** and must be consciously configured for a token API.
- Jackson 3 (`tools.jackson`) is the default JSON mapper.
- Hibernate 7 / Spring Data 2025.1 under the hood; `@Version` optimistic locking unchanged.

## 6. Architecture Decision Records

### ADR-001 — Spring Boot 4.2.0 on Java 21

- **Status:** Accepted (user decision, 2026-12-12)
- **Context:** Requirement said "Spring Boot 3". Verification of official docs (spring.io) on 2026-12-12: current stable is 4.2.0; OSS support for 3.5.x ended 2026-06-30; actively supported lines are 4.0.x (ends 2026-12-31), 4.1.x (ends 2027-07-31), 4.2.x (ends 2027-12-31).
- **Decision:** Spring Boot 4.2.0 + Java 21 LTS.
- **Consequences:** current security patches; slightly newer ecosystem (Security 7, Jackson 3) requires Boot-4-specific configuration — captured in this document. Interview note: be ready to explain the Boot 3 → 4 differences (lambda DSL CSRF defaults, starter renames, Jackson 3).
- **Alternatives rejected:** 3.5.16 (OSS-EOL), 4.1.3 (supported but not latest stable).

### ADR-002 — Authentication: JWT access + rotating refresh cookie

- **Status:** Accepted
- **Context:** SPA + stateless REST API; requirement asks for "session or token-based authentication using an appropriate secure design".
- **Decision:**
  - Access token: JWT, HS256 (secret from env var), 15-minute expiry, contains `sub`, `roles`, `email`. Sent in `Authorization: Bearer`. Held in memory only.
  - Refresh token: opaque random 256-bit value, SHA-256 hashed in `refresh_tokens` table, 7-day expiry, httpOnly + SameSite=Strict cookie, **rotated on every refresh**; reuse detection revokes the family.
  - Passwords: BCrypt strength 12.
  - CSRF: disabled for `/api/auth/login` style endpoints is *not* required (no ambient auth); refresh/logout rely on SameSite=Strict + required `X-Requested-With` header on mutations (double-submit style defense). CORS locked to the frontend origin.
- **Consequences:** stateless scaling, no server session store; logout is instant via refresh-token revocation; short access-token life limits stolen-token damage.
- **Known limitation — access-token revocation:** access tokens are stateless and are *not* checked against the database, so server-side revocation of an already-issued access token is not possible; a logged-out/disabled user's access token remains usable until it expires (≤15 minutes). Mitigations: short TTL, refresh-token revocation stops any *new* tokens from being issued, and admin role/disabling changes take effect on the next token issuance. A token blocklist (Redis/db) was rejected as unnecessary complexity for this scope.
- **Related controls (Phase 3):** login rate limiting (in-memory, per email+IP, 429 after N failures; per-instance state, resets on restart); `DemoUserGuard` disables `*@opssphere.local` accounts when the `prod` profile is active; `JwtService` fails startup if the signing secret is missing or shorter than 32 bytes.
- **Alternatives rejected:** server sessions (simpler CSRF story but couples scalability and complicates the "understand tokens" interview story); localStorage JWT (persistable by XSS — rejected on security grounds).

### ADR-003 — Modular monolith over microservices

- **Status:** Accepted
- **Decision:** single backend process, feature packages with service-layer APIs, one database.
- **Consequences:** one deploy, one transactional store, no network partitions; modularity enforced by package rules + tests. Extracting a module later (e.g. analytics) remains possible because cross-module calls go through service interfaces, not entity access.
- **Alternatives rejected:** microservices (ops overhead, distributed transactions — unjustified for this scale).

### ADR-004 — Flyway migrations over JPA `ddl-auto`

- **Status:** Accepted
- **Decision:** schema changes only through versioned SQL in `src/main/resources/db/migration` (`V1__init.sql`, `V2__…`). `spring.jpa.hibernate.ddl-auto=none` in every profile. Testcontainers-free local dev uses the same PostgreSQL instance.
- **Consequences:** schema is reviewable in git, reproducible across environments, and CI can run migrations against a real database. Interview note: explain why `update`/`create` is dangerous in production.
- **Alternatives rejected:** `ddl-auto` (uncontrolled drift), Liquibase (XML/YAML heavier for this project).

### ADR-005 — Server-side pagination/filtering contract

- **Status:** Accepted
- **Decision:** all list endpoints accept `page` (0-based), `size` (default 20, max 100), `sort` (whitelisted fields), plus module-specific filters. Response envelope: `{ content, page, size, totalElements, totalPages }`. Filtering/sorting happen in the database via JPQL/QueryDSL-free Spring Data specifications — never in Java memory.
- **Consequences:** predictable performance and one consistent frontend table component.

### ADR-006 — Audit logging via domain events

- **Status:** Accepted
- **Decision:** services publish `DomainEvent` subclasses (`IncidentCreatedEvent`, `StatusChangedEvent`, …) inside the same transaction; an `@Async`-free `AuditListener` (synchronous, same TX so audit + action commit atomically) writes `audit_logs`. Reads are ADMIN-only query API.
- **Consequences:** auditable actions are explicit in code; adding a new audited action = publish an event, not editing an audit service. Synchronous write keeps audit and business change in one transaction (no "action without audit" rows).
- **Alternatives rejected:** JPA entity listeners (hidden, hard to include actor context), AOP annotations (magic, error-prone ordering).

### ADR-007 — Polling over SSE for live updates

- **Status:** Accepted (Phase 6, 2026-12-14); rationale corrected in Phase 7, 2026-12-15
- **Decision:** live-ish data (dashboard aggregates, incident lists, SLA deadlines) refreshes via client-side polling (30 s normal, 15 s on the incidents list) plus React Query invalidation on every mutation. Server-Sent Events are deferred beyond this phase.
- **Rationale (corrected):** the *native* `EventSource` API cannot set an `Authorization` header, so *that API* would need the token in the query string — tokens in URLs leak through logs, proxies and browser history. Correction: SSE as a technique is not inherently token-in-query — a fetch-based stream reader (`fetch` + `ReadableStream` over `text/event-stream`) sends the Bearer header fine, and cookie-based SSE rides the existing refresh cookie. Polling is still the right v1 trade-off: mutation invalidation already keeps every screen fresh, a single-instance deployment gains little from a held-open stream, and polling reuses the exact authenticated GET paths — one code path to secure, test and observe. Revisit fetch-based SSE if multi-instance scale or sub-second freshness becomes a requirement.
- **Consequences:** no extra connection state to manage server-side; every screen stays correct after mutations through query invalidation. Trade-off: up to 30 s staleness for passive viewers.
- **Alternatives rejected:** native `EventSource` with token in query (secret leakage); native `EventSource` with a second cookie-auth stream endpoint (extra CSRF/authorization surface for little gain); WebSocket (heavier protocol, same header problem as `EventSource`); fetch-based SSE (technically viable — deferred, not rejected on security grounds).

## 7. Error Handling Contract

All errors return a single shape:

```json
{ "timestamp": "...", "status": 409, "error": "Conflict",
  "code": "INVALID_TRANSITION", "message": "Cannot move CLOSED to IN_PROGRESS",
  "path": "/api/incidents/INC-20261212-0042/transition", "fieldErrors": [] }
```

Mapping: validation → 400 `VALIDATION_ERROR`; unauthenticated → 401; forbidden → 403; not found → 404; business rule (workflow/SLA) → 409; optimistic-lock conflict → 409 `CONFLICT`; unexpected → 500 (generic message, full stack only in server log).

## 8. Frontend–Backend Interaction

- Dev: Vite dev server on 5173 proxies `/api` → `localhost:8080` (no CORS pain during development).
- Prod (Phase 8 containers): nginx serves the built `dist/` and reverse-proxies `/api/` to the backend over the private compose network — one public origin (`http://localhost:8088`), so cookies stay same-site and CORS never applies. Only the frontend publishes a host port; actuator/Swagger are not proxied. (An earlier draft of this document planned Spring-served static files in a single container; the approved Phase 8 topology uses the nginx frontend container instead — see `DEPLOYMENT.md`.)
- Data fetching: a small typed `apiClient` wrapper attaches the in-memory access token, handles 401 → refresh-once → retry, and maps errors to a toast. No heavyweight data library in v1 (keep dependencies honest).

## 9. Diagrams

### 9.1 Incident lifecycle (typed workflow T1–T7)

Rules are enforced in `IncidentService.transition()`; anything not drawn here → `409 INVALID_TRANSITION`.

```mermaid
stateDiagram-v2
    [*] --> OPEN : create (ticket + SLA snapshot)
    OPEN --> ASSIGNED : T1 ADMIN + assigneeId
    ASSIGNED --> OPEN : T2 ADMIN (unassign)
    ASSIGNED --> IN_PROGRESS : T3 assignee starts work
    IN_PROGRESS --> RESOLVED : T4 assignee + resolutionNote\n(late → RESOLVED_LATE breach, same TX)
    RESOLVED --> IN_PROGRESS : T5 reopen\nADMIN anytime / EMPLOYEE own ≤72h\n(sla_deadline += time resolved, cycle++)
    RESOLVED --> CLOSED : T6 ADMIN
    CLOSED --> IN_PROGRESS : T7 ADMIN\n(clears assignee, shifts SLA, cycle++)
    CLOSED --> [*]
```

### 9.2 Idempotent create (crash-consistency limits included)

```mermaid
sequenceDiagram
    participant C as Client
    participant I as IncidentController
    participant K as IdempotencyService
    participant DB as PostgreSQL
    C->>I: POST /api/incidents (Idempotency-Key?)
    alt no key
        I->>DB: plain create
        I-->>C: 201
    else key present
        K->>DB: INSERT idempotency_keys (PROCESSING)
        Note over DB: UNIQUE(user, operation, key)<br/>one winner per key
        alt claim won
            K->>DB: business insert (incident)
            K->>DB: UPDATE → COMPLETED + status + body
            K-->>C: 201
        else row COMPLETED, same payload hash
            K-->>C: replay stored status + body
        else row COMPLETED, different hash
            K-->>C: 409 IDEMPOTENCY_PAYLOAD_MISMATCH
        else row PROCESSING, fresh (<300s)
            K-->>C: 409 IDEMPOTENCY_IN_PROGRESS
        else row PROCESSING, stale (≥300s)
            K->>DB: delete stale claim (+metric)
            Note over K: re-execute request
        end
    end
```

### 9.3 SLA monitoring (snapshot, sweep, late-resolve, reopen)

```mermaid
flowchart TD
    A[Incident created] --> B[Snapshot: policy id +<br/>original_sla_deadline + effective sla_deadline]
    B --> C{now past sla_deadline?}
    C -- no --> D[Live countdown in UI]
    C -- yes, still open --> E[SlaMonitorScheduler sweep<br/>every 60s]
    E --> F[(sla_breaches<br/>UNIQUE incident+cycle<br/>ON CONFLICT DO NOTHING)]
    F --> G[audit SLA_BREACHED +<br/>counter opssphere.sla.breaches]
    B --> H[IN_PROGRESS → RESOLVED]
    H --> I{resolved after deadline?}
    I -- yes --> J[insert RESOLVED_LATE<br/>in same transaction]
    J --> F
    H --> K[Reopen T5/T7]
    K --> L[sla_deadline += time spent resolved<br/>sla_cycle++]
    L --> C
```

### 9.4 CI pipeline (`.github/workflows/ci.yml` — all four jobs green, run 49831470853)

```mermaid
flowchart LR
    S[push / PR / manual] --> B[backend<br/>PostgreSQL service<br/>mvnw verify]
    S --> F[frontend<br/>npm ci → lint → test → build]
    S --> C[container<br/>compose config → build →<br/>up --wait → curl smoke → down -v]
    S --> O[dependency-check<br/>OWASP, failBuildOnCVSS=10<br/>+ suppression file]
    B -->|failure| AB[(surefire-reports artifact)]
    O -->|failure| AO[(scan report artifact)]
```
