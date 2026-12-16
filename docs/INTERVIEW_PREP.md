# OpsSphere — Interview Preparation (Phase 10)

35 project-specific Q&A across 15 topics. Every answer follows the same
shape: **concept → how OpsSphere implements it → source files → evidence →
limitations/alternatives**, with difficult follow-ups a product-company
interviewer would ask. Nothing here is invented — file paths and test names
exist in this repository.

---

## 1. Java and Spring Boot

**Q1. Why Spring Boot, and what does "auto-configuration" actually buy you?**
- *Concept:* Spring Boot inspects the classpath and beans and wires
  standard infrastructure (datasource, security, Jackson, health) with
  sensible defaults; you override via properties instead of XML.
- *OpsSphere:* A single `@SpringBootApplication` process; Flyway,
  datasource, Jackson 3, Actuator and Spring Security all activate from
  `backend/src/main/resources/application.properties` plus the
  `spring.config.import=optional:file:../.env[.properties]` chain that lets
  a repo-root `.env` feed local runs without exporting shell variables.
- *Files:* `OpssphereBackendApplication.java`, `application.properties`,
  `config/SecurityConfig.java`.
- *Evidence:* `contextLoads` test; `FlywayMigrationTest` (4 tests) proves
  migrations apply on boot.
- *Limitation:* auto-config magic hides wiring — that's why
  `SecurityConfig` states its filter order explicitly (see Q28).
- *Follow-up:* "How would you debug a bean that isn't injected?" — check
  `spring-boot` actuator `/actuator/beans`, profile-specific config, and
  component-scan base packages.

**Q2. Where do you put transaction boundaries, and why not in controllers?**
- *Concept:* `@Transactional` belongs on the service method that owns a
  business unit of work; controllers stay thin (HTTP mapping only).
- *OpsSphere:* Every state change (create, transition, assign, role change)
  is a service method; `IncidentService.transition()` updates the incident,
  inserts history, optionally inserts an SLA breach and audit event in ONE
  transaction — the T4 late-resolve breach cannot exist without the
  transition succeeding.
- *Files:* `incident/IncidentService.java`, `sla/SlaBreachRepository.insertIfAbsent`.
- *Evidence:* `SlaBreachTest` — breach + transition observed together;
  `IdempotencyTest` shows business TX separate from the idempotency claim.
- *Limitation:* the idempotency claim is deliberately OUTSIDE the business
  TX (crash-window trade-off, Q17).
- *Follow-up:* "What is the default propagation?" — `REQUIRED`; nested
  services join the existing TX, which is why the audit listener sees the
  same commit.

**Q3. How does the app distinguish dev from production behavior?**
- *Concept:* profiles/flags gate risky behavior; production must fail fast
  on missing secrets.
- *OpsSphere:* `docker-compose.prod.yml` forces `OPSSPHERE_ENV=production`,
  demo data off, secure cookies, API docs off, and uses `${VAR:?msg}` so
  compose refuses to start without real secrets; a `DemoUserGuard` disables
  demo accounts when the prod profile is active.
- *Files:* `docker-compose.prod.yml`, `security/DemoUserGuard.java`,
  `demo/DemoDataRunner.java`.
- *Evidence:* `DemoProdGuardTest` (3), `disablesEnabledDemoUsersWhenProdProfileIsActive`.
- *Follow-up:* "What if someone sets the flag but not the profile?" — both
  flags must agree (`opssphere.demo-data.enabled` AND env), a double guard.

## 2. REST APIs and layered architecture

**Q4. Describe the layers and what each is allowed to know.**
- *Concept:* Controller (HTTP) → Service (business rules, transactions) →
  Repository (SQL) → database; each layer only calls downward.
- *OpsSphere:* Controllers bind dedicated request records (never JPA
  entities — mass-assignment prevention), services own workflow/SLA rules,
  repositories return projections (`IncidentSummary` record) so list pages
  never trigger lazy loads.
- *Files:* `incident/IncidentController.java`, `IncidentService.java`,
  `IncidentSearchRepositoryImpl.java`, `incident/dto/*`.
- *Evidence:* `IncidentValidationTest` (8), `IncidentQueryTest` (8).
- *Follow-up:* "Where would you add a new field to the API?" — DTO +
  service mapping + validation; entity changes are a separate migration
  concern.

**Q5. What's your pagination contract and why not offset everywhere?**
- *Concept:* stable envelope `{content, page, size, totalElements,
  totalPages}`; offset pagination is simple but drifts under writes.
- *OpsSphere:* Spring `Page` mapped to the envelope; whitelisted `sort`
  (`CREATED|UPDATED|SLA_DEADLINE|TICKET|PRIORITY`, default CREATED with
  `id` as tiebreaker) — unknown sort → `400 INVALID_SORT`
  (`IncidentService.java:181`).
- *Files:* ADR-005 in `docs/ARCHITECTURE.md`, `IncidentSearchRepositoryImpl.orders()`.
- *Evidence:* `IncidentQueryTest.defaultSortIsNewestFirst`,
  `blankTransitionTargetReturns400`-style validation tests.
- *Limitation:* offset (not keyset) — fine at demo scale; keyset would be
  the upgrade for millions of rows.
- *Follow-up:* "How do you keep total counts fast?" — filtered `count` query
  on indexed predicates; consider estimated counts at scale.

## 3. PostgreSQL and database design

**Q6. Show me a deliberate denormalization and justify it.**
- *Concept:* breaking 3NF is a sin only if unmanaged; snapshots are a
  classic justified exception.
- *OpsSphere:* `incidents.sla_policy_id` + `original_sla_deadline` are
  written once at creation so history survives policy edits; effective
  `sla_deadline` is mutable (reopen shifts it). `docs/DATABASE_DESIGN.md`
  §2.4 states the rule: edits never rewrite existing deadlines.
- *Files:* `V1__init_schema.sql`, `V7__add_sla_breaches.sql`,
  `docs/DATABASE_DESIGN.md`.
- *Evidence:* `SlaPolicyTest.editingPolicyNeverRewritesExistingDeadlines`.
- *Follow-up:* "What breaks if you UPDATE the policy row in place?" —
  historical tickets would silently change meaning; audit trail would lie.

**Q7. When would you use a Postgres advisory lock instead of a row lock?**
- *Concept:* advisory locks are application-defined keys with no table
  row; perfect for "guard a check-then-act across transactions".
- *OpsSphere:* last-admin protection: `pg_advisory_xact_lock(0x0_5053_5048L)`
  ("SPSH") serializes concurrent demotions BEFORE counting enabled admins —
  two simultaneous demotions of each other cannot both pass the check.
- *Files:* `user/UserService.lockLastAdminCheck` (≈line 138), constant at
  line 33.
- *Evidence:* `LastAdminConcurrencyTest.concurrentDemotionsNeverLeaveZeroEnabledAdmins`.
- *Limitation:* key must be stable across instances (compile-time constant);
  lock dies with the session — `xact` scope is automatic.
- *Follow-up:* "Why not `SELECT ... FOR UPDATE` on a settings row?" — no
  suitable row exists; creating a singleton row just for locking is
  heavier than an advisory key.

**Q8. What indexes back the incident list, and how do you know they're used?**
- *Concept:* index the predicates and sort keys you actually query.
- *OpsSphere:* `docs/DATABASE_DESIGN.md` §5 lists them: status/priority/
  assignee/reporter foreign keys, `created_at`, `ticket_number` UNIQUE,
  `refresh_tokens(user_id)`, `sla_breaches(incident_id, cycle)` UNIQUE,
  `idempotency_keys(user_id, operation, idempotency_key)` UNIQUE.
- *Evidence:* `EXPLAIN` during development (documented in DATABASE_DESIGN);
  `databaseRejectsDuplicateTicketNumbers` proves the unique backstop.
- *Follow-up:* "A query still seq-scans — what next?" — check stats/
  `ANALYZE`, composite index matching predicate order, function-based
  expressions (e.g., `lower(title)` for case-insensitive search).

## 4. Authentication, JWT and RBAC

**Q9. JWT vs server sessions — what did you choose and why?**
- *Concept:* sessions put state on the server (easy revocation, sticky or
  shared store); JWTs carry claims statelessly (scale-out, no shared store,
  but revocation is hard).
- *OpsSphere:* hybrid (ADR-002): 15-minute HS256 access JWT held **in
  memory only** + opaque refresh token in an `HttpOnly; SameSite=Strict`
  cookie, SHA-256-hashed in `refresh_tokens`.
- *Files:* `auth/RefreshTokenService.java`, `security/JwtService.java`,
  `docs/ARCHITECTURE.md` ADR-002.
- *Evidence:* `AuthFlowTest` (13 tests), `JwtServiceTest` (5).
- *Limitation:* revoked/disabled user's access token stays valid up to
  15 min — documented; alternatives: short TTL + denylist, or sessions.
- *Follow-up:* "How do you rotate the JWT signing secret?" — dual-key
  verification window; not implemented here (single secret, startup fail-fast).

**Q10. Explain your refresh-token rotation and reuse detection.**
- *Concept:* rotate on every use; a replayed old token means theft →
  revoke the whole family.
- *OpsSphere:* `rotate()` marks the presented token used and issues a new
  one in the same transaction; presenting a used token →
  `401 REFRESH_TOKEN_REUSE` and all descendant tokens for that family are
  revoked. Refresh/logout additionally require `X-Requested-With` (custom
  header ⇒ cross-site requests fail CORS preflight).
- *Files:* `auth/RefreshTokenService.rotate` (≈line 52), `auth/AuthController.java`.
- *Evidence:* `AuthFlowTest` covers rotate, reuse, expiry; CSRF-header
  rejection tests.
- *Limitation:* concurrent tabs can race one rotation — the frontend
  serializes refreshes through a single in-flight promise in `apiClient`.
- *Follow-up:* "Why not sliding sessions?" — they don't detect theft;
  rotation gives a built-in alarm.

**Q11. Where is RBAC enforced — and prove the UI isn't the boundary.**
- *Concept:* authorize on the server at every entry point; UI hiding is
  convenience.
- *OpsSphere:* three layers: (1) filter chain `/api/admin/** →
  hasRole('ADMIN')`, `anyRequest().authenticated()`; (2) `@PreAuthorize` on
  admin methods (e.g., `AnalyticsController.workload`); (3) service-level
  ownership checks (engineer sees assigned, employee sees own). Route guards
  (`RequireRole`) only hide nav items.
- *Files:* `config/SecurityConfig.java`, `frontend/src/routes/guards.tsx`.
- *Evidence:* `AdminAuthorizationTest` (4), `RoleChangeEffectivenessTest`,
  `IncidentVisibilityTest` (6), smoke checks "employee does NOT see Users
  nav" + server-side scope.
- *Follow-up:* "Out-of-scope incident returns 404 — why not 403?" — 403
  confirms existence; 404 avoids ID probing (documented in API.md §1).

## 5. Concurrency and optimistic locking

**Q12. How do you stop two users overwriting each other's edit?**
- *Concept:* JPA `@Version` adds the version to UPDATE ... WHERE version=?
  → zero rows updated → `ObjectOptimisticLockingFailureException` → 409.
- *OpsSphere:* `Incident.version` exposed in DTOs; edit page sends
  `expectedVersion`; conflict → `409 CONFLICT` and the UI re-seeds the
  form from a refetch.
- *Files:* `incident/Incident.java`, `IncidentEditPage.tsx`, error mapping
  in `common/`.
- *Evidence:* optimistic-lock tests in `IncidentUpdateAssignTest`;
  §7 error contract.
- *Follow-up:* "Retry automatically?" — for idempotent PUTs yes (with
  jitter); here the user must merge intent, so we surface 409.

**Q13. Your ticket numbers are race-proof — show the mechanism.**
- *Concept:* `count(*)+1` races; a single-row counter with atomic upsert
  serializes claimants on the row lock.
- *OpsSphere:* `INSERT INTO ticket_counters(day,next_seq) VALUES (today,2)
  ON CONFLICT (day) DO UPDATE SET next_seq = ticket_counters.next_seq+1
  RETURNING next_seq` — one statement, one lock, sequence only increases;
  UNIQUE(ticket_number) is the backstop; V11 backfills restored data with
  GREATEST (never lowers).
- *Files:* `incident/TicketNumberGenerator.java`, `V9__ticket_counters.sql`,
  `V11__ticket_counter_backfill.sql`.
- *Evidence:* `TicketGenerationTest.concurrentCreatorsReceiveUniqueSequentialTickets`,
  `databaseRejectsDuplicateTicketNumbers`,
  `deletingAnIncidentNeverReusesItsTicketNumber`,
  `TicketCounterBackfillTest.backfillDerivesCounterFromExistingTicketsAndGeneratorContinues`.
- *Alternative considered:* Postgres SEQUENCE per day — rejected for
  human-readable per-day numbering.
- *Follow-up:* "What if the counter row is deleted?" — next upsert
  re-creates it at 1... which is why counters are never deleted and V11
  derives from existing tickets.

**Q14. Two admin jobs run at once — how do you make the scheduler safe?**
- *Concept:* idempotent work + unique constraint beats distributed locks
  for "at-least-once with exactly-once effect".
- *OpsSphere:* the 60 s SLA sweep runs `INSERT ... ON CONFLICT DO NOTHING`
  on `sla_breaches(incident_id, cycle)`; overlapping sweeps produce one row.
- *Files:* `sla/SlaMonitorScheduler.java`, `sla/SlaBreachRepository.insertIfAbsent`.
- *Evidence:* `SlaBreachTest.concurrentSchedulerSweepsRecordExactlyOneRow`;
  `SlaMonitorFailureTest.sweepSurvivesFailureAndNextSweepRecovers`.
- *Follow-up:* "What if the pod dies mid-sweep?" — next sweep re-derives
  from current state; breaches are computed, not accumulated.

## 6. Idempotency

**Q15. How does your idempotent create work, end to end?**
- *Concept:* a unique key per logical request; first execution wins,
  replays return the first result.
- *OpsSphere:* `Idempotency-Key` header → INSERT claim row
  `UNIQUE(user_id, operation, key)` (PROCESSING); winner runs business work
  then flips to COMPLETED storing status+body; losers read the row:
  COMPLETED+same SHA-256 fingerprint → replay stored response;
  COMPLETED+different payload → `409 IDEMPOTENCY_PAYLOAD_MISMATCH`;
  fresh PROCESSING → `409 IDEMPOTENCY_IN_PROGRESS`.
- *Files:* `idempotency/IdempotencyService.java`, `V10__idempotency_keys.sql`.
- *Evidence:* `IdempotencyTest.concurrentIdenticalRequestsCreateExactlyOneIncident` (5 tests).
- *Follow-up:* "Why hash the payload?" — prevents silently replaying a
  different request that reused the key.

**Q16. What's the idempotency crash window — and is it really crash-consistent?**
- *Concept:* two writes (business + metadata) without one TX leaves a gap;
  closing the gap either way costs something.
- *OpsSphere:* gap = crash after business commit, before COMPLETED write →
  claim stuck PROCESSING → retries get 409 for up to the 24 h TTL.
  Phase 8: `clearStaleProcessing` reclaims claims older than 300 s and
  increments `opssphere.idempotency.stale_claims` — the stuck-409 window
  shrinks to ≤ 5 min. **Honest limitation: this is NOT full
  crash-consistency — after the reclaim, a retry re-executes the business
  work, so if the original business TX had committed, a duplicate incident
  can be created. Duplicate execution is not impossible.** The alternative
  (replay row inside the business TX) was rejected for v1 because a failed
  business op would roll back the claim and allow double-execution on
  retry; the real fix is an outbox row written in the business TX with a
  separate completion marker.
- *Files:* `IdempotencyService.clearStaleProcessing`, `IdempotencyCleanupScheduler`.
- *Evidence:* `IdempotencyStaleRecoveryTest` (fresh → 409; stale → executes
  again — the test name says "recovery", not "deduplication").
- *Follow-up:* "Design the perfect version." — outbox table written in the
  business TX; consumer marks completion; exactly-once becomes
  at-least-once execution + dedupe on a unique business key.

## 7. SLA management

**Q17. What happens to the SLA clock when a ticket is reopened?**
- *Concept:* paused time shouldn't consume the deadline — shift the
  deadline by the paused duration.
- *OpsSphere:* T5/T7 reopen: `sla_deadline += (now − resolved_at)` (or
  closed_at), clear resolved/closed, `sla_cycle++`. Resolved time never
  counts against the engineer.
- *Files:* `incident/IncidentService.java` (T5 ≈ line 400, T7 ≈ line 420).
- *Evidence:* `SlaBreachTest`, lifecycle tests; history entry records the
  exact shift in minutes.
- *Follow-up:* "What if `resolved_at` is null?" — defensive fallback to
  `closed_at`; both paths covered in T7.

**Q18. Name every way a breach can be recorded and why two.**
- *Concept:* scheduled detection misses edge cases; synchronous detection
  at the moment of the act covers them — but must be idempotent together.
- *OpsSphere:* (1) 60 s sweep → `OVERDUE_ACTIVE` for still-open overdue
  incidents; (2) inside T4, if resolving after the deadline →
  `RESOLVED_LATE` written in the SAME transaction as the transition (evidence
  exists even if the scheduler never runs). Both target the same
  `UNIQUE(incident_id, cycle)` with ON CONFLICT DO NOTHING.
- *Files:* `SlaMonitorScheduler`, `IncidentService` T4 (≈ lines 371–400).
- *Evidence:* `SlaBreachTest` (8), `SlaMonitorFailureTest` (1).
- *Follow-up:* "Why not only the scheduler?" — a resolve-then-close-quick
  sequence could complete between sweeps; synchronous write closes that gap.

## 8. React and TypeScript

**Q19. Why no Redux/Zustand for state?**
- *Concept:* server state ≠ client state; fetching libs solve caching,
  libraries solve global client state.
- *OpsSphere:* server state lives in component-local hooks + a small typed
  `apiClient` (attach token, 401→refresh-once→retry, error→toast); UI
  state (filters, theme) is local. Deliberate "keep dependencies honest"
  (ADR-era decision, `docs/ARCHITECTURE.md` §8).
- *Files:* `frontend/src/services/api.ts`, page components under `src/pages/`.
- *Evidence:* 72 tests pass without a data layer; `sessionRestore.test.tsx`.
- *Limitation:* no cache invalidation across pages — each page refetches.
- *Follow-up:* "When would you add TanStack Query?" — when duplicate fetches
  or stale lists become a real complaint.

**Q20. How do you protect routes by role in the SPA?**
- *Concept:* guards wrap routes; but they're UX only.
- *OpsSphere:* `RequireAuth` / `RequireRole` wrappers around lazy routes in
  `App.tsx`; unauthenticated → redirect `/login`, wrong role → NotFound.
  Nav items hidden the same way; server still enforces (Q11).
- *Files:* `frontend/src/routes/guards.tsx`, `App.tsx` (routes 61–105).
- *Evidence:* `appRoutes.test.tsx`, smoke "employee does NOT see Users nav".
- *Follow-up:* "Direct URL hit by employee to /admin/users?" — guard
  redirects; API calls would 401/403 anyway.

## 9. Frontend performance optimization

**Q21. What's in your performance budget and how did you cut the bundle?**
- *Concept:* route-based code splitting ships only what the route needs.
- *OpsSphere:* all nine pages are `React.lazy` + Suspense; measured build:
  entry `index.js` **313.56 kB (98.76 gz)**, lazy `DashboardPage`
  **495.48 kB (138.07 gz)** (charts), `IncidentDetailPage` 21.25 kB,
  `LoginPage` 3.33 kB, CSS 37.30 kB (7.69 gz); 2,906 modules.
- *Files:* `App.tsx:14-22`, `vite.config.ts`.
- *Evidence:* `npm run build` output (Phase 10 run, recorded in closeout).
- *Limitation:* dashboard chunk is chart-heavy — next step would be manual
  chunks or a lighter chart lib.
- *Follow-up:* "First paint on login?" — entry + LoginPage only ≈ 317 kB
  raw / ≈100 kB gz.

**Q22. What else did you do for perceived performance?**
- *Answer:* Suspense fallbacks (no white screen), `AbortSignal.timeout`
  15 s API / 10 s refresh (no hung requests), optimistic-friendly 409
  handling that re-seeds forms instead of losing input, skeleton-free
  simple lists. Evidence: `services/api.ts`, `sessionRestore` tests.

## 10. Docker and Docker Compose

**Q23. Walk me through your Dockerfile strategy.**
- *Concept:* multi-stage builds separate build tools from runtime image.
- *OpsSphere:* backend: Maven+JDK build stage → JRE runtime stage running
  the fat jar; frontend: Node build stage producing `dist/` → nginx stage
  serving it. Images carry no source, no secrets (secrets via env/secret
  files at runtime).
- *Files:* `backend/Dockerfile`, `frontend/Dockerfile`.
- *Evidence:* `docker compose build` in CI container job; local stack
  Up 3 hours healthy.
- *Follow-up:* "Image size trick you used?" — layer ordering (pom before
  src for dependency caching) — check Dockerfiles.

**Q24. Three compose files — what does each do?**
- *Concept:* overlays = base + deltas, one file per posture.
- *OpsSphere:* `docker-compose.yml` dev defaults (weak documented dev
  password, docs on, port 8088 only); `docker-compose.prod.yml` forces
  production posture + mandatory `${VAR:?}` secrets; `docker-compose.monitoring.yml`
  adds Prometheus on 9090. All three validated with `docker compose config -q`
  (Phase 10).
- *Files:* the three compose files at repo root.
- *Follow-up:* "How do secrets reach prod?" — env at deploy time or
  compose `secrets:` files (scrape token pattern); never in git (`.gitignore`).

## 11. Nginx reverse proxy and stale-DNS debugging

**Q25. Tell me about the 502 where every container was healthy.**
- *Concept:* nginx resolves literal `proxy_pass` hostnames ONCE at config
  load; Docker IPs change when containers restart.
- *OpsSphere:* recreated backend → new IP → nginx kept proxying to the dead
  IP → 502 while healthchecks passed. Reproduced deterministically (healthy
  backend at `.6`, 502 to stale `.5`). Fix: `resolver 127.0.0.11 valid=5s
  ipv6=off;` + `set $backend_upstream http://backend:8080; proxy_pass
  $backend_upstream;` — variable form forces per-request resolution through
  Docker's embedded DNS, bounded to 5 s staleness.
- *Files:* `frontend/nginx.conf` (comments explain why),
  `docs/DEPLOYMENT.md` §11.
- *Evidence:* post-fix backend recreation `.7→.4` → login 200 through the
  untouched frontend; regression 166/166 + 72/72 + smoke 23/23.
- *Follow-up:* "Why not `proxy_pass http://backend:8080/` with a trailing
  slash?" — unrelated; the fix is resolver+variable. "Could you use an
  `upstream {}` block?" — `upstream ... zone ... resolve` needs newer nginx
  than we pinned; rejected for portability.

**Q26. Why same-origin proxy instead of CORS?**
- *Concept:* CORS exists for cross-origin; proxying makes one origin.
- *OpsSphere:* nginx serves the SPA and proxies `/api/` — one origin means
  cookies are same-site naturally, no CORS preflights in prod, and only
  port 8088 is published (backend/db unreachable from the host).
- *Files:* `frontend/nginx.conf`, ADR context in `docs/ARCHITECTURE.md` §8.
- *Follow-up:* "Dev uses Vite proxy + CORS — why different?" — dev
  ergonomics (HMR on 5173) vs prod topology; both configured explicitly.

## 12. Prometheus and observability

**Q27. How is /actuator/prometheus protected, and what was the trap?**
- *Concept:* metrics endpoints leak internals; Prometheus needs stable
  non-JWT auth.
- *OpsSphere:* endpoint is ADMIN-only by default; a file-based scrape
  token (compose secret) with constant-time compare grants access — BUT
  Spring Security 7's `BearerTokenAuthenticationFilter` re-decodes ANY
  `Authorization` header and would 401 a non-JWT. Solution:
  `ActuatorScrapeTokenFilter` runs BEFORE it and wraps the request so the
  downstream filter never sees the header (`ScrapeTokenRequest` masks
  `getHeaders`/`getHeaderNames`). nginx never proxies `/actuator/**` at all.
- *Files:* `security/ActuatorScrapeTokenFilter.java`, `config/SecurityConfig.java`,
  `deploy/prometheus/prometheus.yml`.
- *Evidence:* `ActuatorScrapeTokenFilterTest` (3), `ActuatorAndCorrelationTest` (8),
  live Prometheus target `up=1`, 8 JVM families.
- *Follow-up:* "Why file-based token?" — readable in `docker inspect`
  avoids env leakage; rotation = replace file + restart both sides.

**Q28. How do you correlate a user complaint with logs?**
- *Concept:* one request id across proxies and services in MDC.
- *OpsSphere:* `CorrelationIdFilter` validates `X-Request-Id`
  (`[A-Za-z0-9._-]{1,64}` else fresh UUID), puts it in MDC and echoes it;
  nginx forwards `X-Request-Id: $request_id`; log pattern `[%X{requestId:-}]`.
- *Files:* `common/web/CorrelationIdFilter.java` (line 35), `nginx.conf`.
- *Evidence:* `ActuatorAndCorrelationTest` echo/propagation assertions;
  smoke sends correlatable requests.
- *Follow-up:* "Why validate the header?" — log injection: unvalidated
  attacker input in logs (newlines/forged entries).

## 13. Automated testing

**Q29. Describe your test pyramid with real numbers.**
- *Concept:* many fast unit/slice tests, fewer integration, few E2E.
- *OpsSphere:* **166 backend** (JUnit + MockMvc + real Postgres slices:
  validation, visibility, concurrency, idempotency, SLA, auth, actuator),
  **72 frontend** (Vitest + Testing Library, jsdom), **23 browser smoke**
  (headless Edge over CDP — no Playwright dependency), plus OWASP scan in
  CI. Phase 10 rerun: all green.
- *Files:* `backend/src/test/java/**`, `frontend/src/**/*.test.tsx`,
  `frontend/scripts/browser-smoke.mjs`.
- *Evidence:* surefire XMLs 166/0 failures; vitest 13 files/72; smoke 23/23.
- *Follow-up:* "Why not Selenium/Playwright?" — CDP over bundled Edge
  keeps zero extra deps; trade-off = Chromium-only, more brittle selectors.

**Q30. How do you test a race condition reliably?**
- *Concept:* force interleaving with latches/barriers instead of sleeping.
- *OpsSphere:* `LastAdminConcurrencyTest` and
  `TicketGenerationTest.concurrentCreators...` use `CountDownLatch` so both
  threads hit the check simultaneously; the assertion is about the INVARIANT
  (≥1 admin, unique numbers), not timing.
- *Files:* those test classes under `backend/src/test/java/com/opssphere/`.
- *Evidence:* they fail if the advisory lock/counter is removed (reverted
  during development — documented in case studies).
- *Follow-up:* "Flaky?" — invariant-based assertions + real DB constraints
  keep them deterministic.

## 14. GitHub Actions CI

**Q31. Design your pipeline and justify the jobs.**
- *Concept:* parallel independent jobs, fail fast, cache aggressively.
- *OpsSphere:* four jobs on push/PR: **backend** (PostgreSQL service
  container + `mvnw verify`, uploads surefire on failure), **frontend**
  (`npm ci` → lint → test → build), **container** (`compose config -q` for
  dev+prod, build, `up --wait`, curl smoke through nginx, `down -v`),
  **dependency-check** (OWASP, NVD cache keyed on pom.xml). Permissions
  pinned to `contents: read`; no deploy/push steps ever.
- *Files:* `.github/workflows/ci.yml`.
- *Evidence:* all four jobs green on GitHub — run
  [49831470853](https://github.com/mohitashwin/opssphere/actions/runs/49831470853)
  (2026-12-16): backend 1m47s, frontend 39s, container 1m32s,
  dependency-check 5m39s (NVD key consumed, 448,115 records, 122 MB
  data cache saved). Local equivalents also green (Phase 10).
- *Follow-up:* "Why not one big job?" — parallelism + clearer failure
  attribution; service containers only where needed (backend).

**Q32. Why `failBuildOnCVSS=10` with a suppression file?**
- *Concept:* fail on criticals, but allow reviewed, time-boxed exceptions.
- *OpsSphere:* scan exits 0 only because the two DOMPurify CVEs inside
  swagger-ui's bundle are SUPPRESSED with written justification (admin-only
  swagger, disabled in prod, upstream unfixed at 5.36.0) and a removal
  condition (DOMPurify ≥ 3.5.0). **The vulnerabilities are not fixed —
  they're accepted with compensating controls.**
- *Files:* `backend/dependency-check-suppressions.xml`,
  `docs/SECURITY_REVIEW.md`.
- *Evidence:* Phase 10 re-run: exit 0, report contains both CVE IDs,
  79 dependencies scanned.
- *Follow-up:* "What if a CVSS 9.8 appears tomorrow?" — build stays green
  (below 10) but shows in report; policy choice to lower threshold later.

## 15. Security and architectural trade-offs

**Q33. Pick one security control you're proudest of and one you rejected.**
- *Proud:* last-admin advisory lock + 404-not-403 scoping + rotation with
  reuse detection — each backed by dedicated tests (Q7, Q11, Q10).
- *Rejected:* global API rate limiting (no Redis in v1; single instance;
  login limiter covers credential stuffing) — documented as limitation #1
  in `docs/SECURITY_REVIEW.md`.
- *Follow-up:* "When does the in-memory login limiter break?" — multiple
  backend instances (per-instance state) or restart (state lost).

**Q34. XSS: where does the token live and what's the residual risk?**
- *Concept:* localStorage is readable by any injected script; memory is
  not persisted.
- *OpsSphere:* access token in a JS variable (memory), refresh in HttpOnly
  cookie (JS can't read), CSP header with `frame-ancestors 'none'`,
  React escaping by default; password hashing BCrypt cost 12.
- *Files:* `services/api.ts` (tokenStore), `SecurityConfig` (CSP).
- *Evidence:* `SecurityBaselineTest`, checklist rows 6–7/17–20 in
  SECURITY_REVIEW.
- *Residual:* XSS that executes in-page can still call the API as the user
  until token expiry — no token can prevent that; CSP + short TTL bound it.

**Q35. If you had one more sprint, what would you change architecturally?**
- *Honest answer:* (a) keyset pagination for the list endpoint;
  (b) move the idempotency replay row into the business transaction via an
  outbox (closes Q16's window); (c) shared rate-limit store before scaling
  out; (d) trim the dashboard chunk. Each has a case study or limitation
  entry citing the current behavior — no rewrite proposed without cause.

---

### Rapid-fire revision list (30 seconds each)

- Ticket number race → atomic upsert counter (V9).
- Last-admin race → `pg_advisory_xact_lock`.
- 502 mystery → nginx one-time DNS; resolver + variable proxy_pass.
- Refresh theft → rotation + family revocation.
- Edit conflict → `@Version` → 409.
- Duplicate create → Idempotency-Key claim/replay.
- Reopen SLA → deadline shift by paused time, cycle++.
- Breach evidence → two idempotent writers, one unique key.
- Metrics auth → file token + request wrapper (Spring Security 7 trap).
- Scope leak → SQL-side scoping, 404 not 403.
