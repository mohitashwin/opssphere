# OpsSphere — Engineering Case Studies

Eight deep dives into non-trivial problems solved in this codebase. Each
section states the problem, the implemented solution, where the code lives,
the *actual* evidence (test names, measured numbers, observed runs), and
the trade-offs accepted. Nothing here is hypothetical — every claim maps to
a file you can open.

---

## 1. Atomic ticket generation

**Problem.** Ticket numbers (`INC-YYYYMMDD-NNNN`) were originally derived
from `SELECT count(*)+1` for the day. Two concurrent creates could compute
the same number (unique-constraint collisions → 500s), and deleting a
ticket made the count go *down*, so numbers could be reissued — a serious
integrity problem for a system whose whole point is an auditable trail.

**Solution.** A dedicated `ticket_counters(day, next_seq)` table (V9). The
generator upserts the current UTC day and claims the next sequence inside
one statement (`ON CONFLICT … DO UPDATE … RETURNING`), so the database
serializes claimants on the row lock. The sequence only ever increases;
deletion cannot cause reuse. `UNIQUE (ticket_number)` remains the final
backstop — on the rare collision the generator retries and gives up with
`TICKET_GENERATION_FAILED`. Migration V11 backfills counters from tickets
that predate the table (restored backups), using `GREATEST` so an existing
counter is never lowered and skipping `INC-DEMO-*` fixtures.

**Code.** `backend/src/main/java/com/opssphere/incident/TicketNumberGenerator.java`;
`db/migration/V9__ticket_counters.sql`, `V11__ticket_counter_backfill.sql`.

**Evidence.**
- `TicketGenerationTest.concurrentCreatorsReceiveUniqueSequentialTickets`
  — parallel creators receive unique, sequential numbers.
- `TicketGenerationTest.databaseRejectsDuplicateTicketNumbers` — the DB
  constraint really rejects duplicates.
- `TicketGenerationTest.deletingAnIncidentNeverReusesItsTicketNumber`.
- `TicketCounterBackfillTest.backfillDerivesCounterFromExistingTicketsAndGeneratorContinues`
  — self-contained fixture (`INC-20310515-0042` on a synthetic future day)
  proves the backfill yields 42, is idempotent, and the generator continues
  with 0043/0044.
- Applied on both the long-lived dev database and a fresh container boot
  (`flyway_schema_history`: 11/11 `success`).

**Trade-offs.** One extra row-upsert per create (negligible at this
scale; the row lock is held for milliseconds). Counter days are UTC, so a
local-midnight boundary can be surprising in UI date filters — accepted and
documented. An alternative (Postgres `SEQUENCE`) would need a new sequence
per day or a gap-tolerant format; the counter table keeps the human-readable
per-day numbering the requirements ask for.

---

## 2. Idempotency and crash-consistency limitations

**Problem.** `POST /api/incidents` from a flaky network can be retried.
Without protection each retry creates another ticket. The classic fix —
"a unique key table" — has a subtle crash window: if the business insert
commits but the process dies before the idempotency row is written, the
client's retry sees a `PROCESSING` row and gets `409` for the entire TTL
(24 h), i.e. the ticket exists but the client can never learn its number
from the replay path.

**Solution.** `idempotency_keys` (V10) with `UNIQUE (user_id, operation,
idempotency_key)` as the concurrency arbiter: exactly one claim wins;
losers read the winner's row — `COMPLETED` → replay stored status+body,
fresh `PROCESSING` → `409 IDEMPOTENCY_IN_PROGRESS`, different SHA-256
payload fingerprint → `409 IDEMPOTENCY_PAYLOAD_MISMATCH`. On work failure
the claim is released so the same key can retry cleanly.

Crash handling (Phase 8, **partial**): `clearStaleProcessing` treats a
`PROCESSING` row older than `processing-timeout-seconds` (default 300 s)
as abandoned — deletes it, increments `opssphere.idempotency.stale_claims`,
and lets the next retry claim and execute. This shrinks the "stuck 409"
window from 24 h to ≤ 5 minutes, **but it is not full crash-consistency**:
if the crash happened *after* the business insert committed, the reclaim
means the next retry **re-executes the business work and can create a
second ticket** — duplicate execution is possible in that window. Exactly-once
would require the replay row to commit atomically with the business row
(outbox pattern), which v1 deliberately does not do.

**Code.** `idempotency/IdempotencyService.java` (claim → execute →
complete/release, `clearStaleProcessing`), `IdempotencyCleanupScheduler`,
`db/migration/V10__idempotency_keys.sql`.

**Evidence.**
- `IdempotencyTest.concurrentIdenticalRequestsCreateExactlyOneIncident`.
- `IdempotencyStaleRecoveryTest` — fresh claim → `409`; stale claim (old
  `created_at`) → work executes, counter increments.
- Live counters: `opssphere.idempotency.claims`, `opssphere.idempotency.stale_claims`.
- Requests without the header are untouched (backward compatible), covered
  by the plain-create tests.

**Trade-offs (honest limitation).** Full atomicity would require writing
the replay row *inside* the business transaction (or an event/outbox). We
deliberately kept the claim outside the business TX so a failed business
operation releases the claim instead of rolling back the idempotency row.
Residual risk: a crash inside the window still yields `409` for up to 300 s
before self-healing — documented in `docs/DEPLOYMENT.md` §12 and README
Known limitations. Fingerprinting uses canonical JSON of the request, so
semantically-equal-but-different-key-order payloads still mismatch — a
deliberate "exact replay" contract.

---

## 3. RBAC and last-admin concurrency protection

**Problem.** Three roles (ADMIN/ENGINEER/EMPLOYEE) with a detailed
permission matrix, enforced server-side only. Two sharp edges: (a) two
admins simultaneously demoting/disabling *each other* could both pass the
"is another enabled admin left?" check and leave the system with zero
admins — lockout; (b) authorization checks scattered through UI code are
not security.

**Solution.** Central `SecurityFilterChain` (`/api/admin/**` →
`hasRole('ADMIN')`, `anyRequest().authenticated()`, method security via
`@PreAuthorize` as defense in depth) plus service-layer ownership checks
(engineer sees only assigned incidents; employee only own — out-of-scope
returns **404**, not 403, to avoid existence leaks). The last-admin check
runs under a **transaction-scoped Postgres advisory lock**
(`pg_advisory_xact_lock`, constant key `"SPSH"`), so concurrent demotions
serialize: the second transaction waits, then sees the first one's result
and fails with `409 LAST_ADMIN`.

**Code.** `config/SecurityConfig.java`, `user/UserService.java`
(`lockLastAdminCheck` ≈ line 138, guards at ≈ lines 88–114),
`security/` package (JWT filter, `UserPrincipal`).

**Evidence.**
- `LastAdminConcurrencyTest.concurrentDemotionsNeverLeaveZeroEnabledAdmins`.
- `AdminAuthorizationTest` (role denials), `UserManagementTest`,
  `AdminAuthorizationTest.adminRoleCannotBeRemovedFromLastAdmin`.
- Visibility suites: `employeeListOnlyContainsOwnIncidents`,
  `engineerSeesOnlyAssignedOrOwnIncidents`, `anonymousCallerCannotReadIncidents`
  — the matrix rows in `docs/REQUIREMENTS.md` §3 map 1:1 to tests.
- The advisory lock key is a compile-time constant, so it is stable across
  restarts and instances sharing one database.

**Trade-offs.** Advisory locks only coordinate within one database (fine
for a single-primary deploy; a multi-instance setup still works because the
lock is DB-side, unlike JVM locks). Hiding UI buttons is convenience only —
the code comments and tests state repeatedly that the backend is the sole
enforcement point. 404-vs-403 for out-of-scope reads trades a slightly
harder debugging story for no information disclosure.

---

## 4. Refresh-token rotation

**Problem.** Stateless JWT access tokens cannot be revoked early; putting
long-lived tokens in `localStorage` exposes them to XSS. A stolen refresh
cookie must be detectable.

**Solution (ADR-002).** Two-token design:
- **Access:** JWT HS256, 15 min, held **in memory only** (never persisted —
  XSS cannot exfiltrate what is not on disk), sent as `Authorization: Bearer`.
- **Refresh:** opaque 256-bit random value, stored **SHA-256 hashed** in
  `refresh_tokens`, delivered as `HttpOnly; SameSite=Strict` cookie scoped
  to `/api/auth`, **rotated on every refresh** — the presented token is
  revoked and a new one issued.
- **Reuse detection:** presenting an already-rotated token means the cookie
  leaked → the whole token *family* is revoked (`401 REFRESH_TOKEN_REUSE`)
  and the user must re-login.
- Refresh/logout additionally require `X-Requested-With: XMLHttpRequest` —
  a cross-site attacker cannot set a custom header without failing the CORS
  preflight the server denies (double-submit-style CSRF defense without
  ambient-auth CSRF tokens).
- BCrypt cost 12; login rate limit 5 failures / 15 min per email+IP.

**Code.** `auth/RefreshTokenService.java` (`rotate` ≈ line 52),
`auth/AuthController.java`, `security/JwtService.java`,
`security/LoginRateLimiter.java`, `config/SecurityConfig.java`.

**Evidence.**
- `AuthFlowTest` (full login → refresh → rotated cookie → logout sequence,
  reuse detection), `LoginRateLimitTest.blocksAtThresholdWith429` and
  `allowsAttemptsBelowThreshold`.
- `disablesEnabledDemoUsersWhenProdProfileIsActive` — demo accounts are
  force-disabled under the `prod` profile (`DemoUserGuard`).
- Cookie flags asserted in tests: `HttpOnly`, `SameSite=Strict`, path
  `/api/auth`; `Secure` follows `OPSSPHERE_COOKIE_SECURE` (forced true by
  the production overlay).

**Trade-offs.** The documented limitation: an issued *access* token stays
valid up to 15 min after logout/disable (stateless), mitigated by the short
TTL and refresh revocation blocking new issuance; a global blocklist was
rejected as unnecessary complexity for this scope. Rotation on every refresh
means concurrent tabs can race (one tab's refresh revokes the cookie the
other tab holds) — acceptable because the frontend serializes refreshes
through a single in-flight promise in `apiClient`.

---

## 5. SLA monitoring

**Problem.** Requirements demand per-priority resolution targets, live
countdowns, breach evidence, and correct behavior across the reopen
lifecycle — including "the time spent resolved must not consume the SLA
window". Naive `deadline = created + N` breaks on reopen; a scheduler that
marks the same incident overdue every minute pollutes the audit log.

**Solution.**
- **Snapshot semantics:** `sla_policy_id` + `original_sla_deadline` written
  once at creation (immutable historical fact, deliberate 3NF deviation);
  `sla_deadline` is the *effective* deadline.
- **Pause/shift on reopen (T5/T7):** `sla_deadline += (now − resolved_at)`
  (or `closed_at`), `resolved_at` cleared, `sla_cycle++` — so resolved time
  never counts against the engineer.
- **Two idempotent breach writers** into `sla_breaches`
  (`UNIQUE (incident_id, cycle)` + `ON CONFLICT DO NOTHING`):
  1. `SlaMonitorScheduler` sweep every 60 s → `OVERDUE_ACTIVE` for open
     incidents past the deadline;
  2. synchronous write at `IN_PROGRESS → RESOLVED` when late →
     `RESOLVED_LATE`, recorded in the same transaction as the transition so
     the evidence exists even if the scheduler never runs.
- A failing sweep logs and is retried next cycle (idempotent), so the
  monitor self-recovers — no partial-state cleanup needed.

**Code.** `sla/SlaMonitorScheduler.java`, `sla/SlaBreachRepository`
(`insertIfAbsent`), transition T4/T5/T7 in `incident/IncidentService.java`
(≈ lines 371–430), `db/migration/V7__add_sla_breaches.sql`.

**Evidence.**
- `SlaBreachTest.concurrentSchedulerSweepsRecordExactlyOneRow` — two
  overlapping sweeps → one row.
- `SlaMonitorFailureTest.sweepSurvivesFailureAndNextSweepRecovers`.
- `SlaPolicyTest.editingPolicyNeverRewritesExistingDeadlines` — policy edits
  don't retroactively move existing tickets.
- Late-resolution path: `T4` records `RESOLVED_LATE` + audit entry +
  `opssphere.sla.breaches{kind=...}` counter in one transaction.
- Container run: `GET /api/analytics/breached` returned real rows against
  the demo dataset; admin audit shows `SLA_BREACHED` events.

**Trade-offs.** 60-second sweep granularity means a breach is detected up
to a minute late — fine for SLA reporting, not for sub-second alerting
(Prometheus alerting on `opssphere.sla.breaches` is the intended real-time
path). Breach rows are append-only and never updated; if a future requirement
needs "breach resolved" states, that is a new migration, not an UPDATE.
Calendar-hour policies (not business hours) were specified by the
requirements and kept.

---

## 6. Frontend bundle optimization

**Problem.** A React 19 SPA that starts as one Vite bundle ships admin,
analytics and chart code to employees who never open those screens; a naive
build put everything in `index.html`'s single `<script>`.

**Solution.** Route-level code splitting with `React.lazy` for all nine
page components (`App.tsx` lines 14–22) + `Suspense` fallbacks; Vite emits
per-route chunks automatically. Shared vendor code stays in the entry
chunk; heavy admin/analytics pages (charts, audit table) load only on
navigation. `tsc -b` gates type errors before `vite build`; oxlint runs
separately with zero configured warnings.

**Code.** `frontend/src/App.tsx` (lazy imports), `frontend/vite.config.ts`.

**Evidence — actual production build output** (`npm run build`, Phase 9):

| Chunk | Size | Gzip |
|---|---|---|
| `index-*.js` (shared entry) | 313.56 kB | 98.75 kB |
| `DashboardPage-*.js` (lazy) | 495.48 kB | 138.08 kB |
| `IncidentDetailPage-*.js` (lazy) | 21.25 kB | 5.83 kB |
| `AdminAuditPage-*.js` (lazy) | 7.96 kB | — |
| `LoginPage-*.js` (lazy) | 3.33 kB | — |
| CSS | 37.00 kB | 7.64 kB |

2,906 modules transformed; total first-load for the login path ≈
entry + login chunk only. Browser smoke (23 checks) exercises the lazy
routes end-to-end in the containerized build.

**Trade-offs.** The dashboard chunk (495 kB) is dominated by the charting
library — it loads *after* login for the landing route, which is the right
place for it, but it is the next optimization target (manual chunking or a
lighter chart lib). `React.lazy` adds a Suspense flash on slow links;
`suspense` fallbacks are deliberate. Tests import pages directly (see
`frontend/src/test/setup.ts` note about parallel lazy loading), so the
split never masks a broken import — CI builds the real bundle.

---

## 7. Docker and nginx stale-DNS bug fix

**Problem.** The containerized stack (`docker-compose.yml`) puts nginx in
front of the backend on a private network with only `:8088` published. A
literal `proxy_pass http://backend:8080;` makes nginx resolve `backend`
**once at startup**. When the backend container is recreated (new IP),
nginx keeps proxying to the dead address: login returns **502 Bad Gateway**
while all four containers show healthy — exactly the field report this fix
addresses. Restarting the frontend "fixed" it, masking the real defect.

**Solution.** Request-time resolution in `frontend/nginx.conf`:

```nginx
resolver 127.0.0.11 valid=5s ipv6=off;   # Docker's embedded DNS
resolver_timeout 5s;
set $backend_upstream http://backend:8080;
proxy_pass $backend_upstream;             # variable → resolved per request
```

The variable form forces nginx through the configured resolver; `valid=5s`
bounds staleness to five seconds regardless of the DNS TTL Docker returns.
The value carries no URI part, so the original request URI passes through
unchanged (verified by the full API suite through the proxy).

**Code.** `frontend/nginx.conf` (comments explain the why),
`docs/DEPLOYMENT.md` §11 troubleshooting row.

**Evidence.**
- **Reproduction:** backend healthy at `172.18.0.6` while a placeholder
  held the old `172.18.0.5`; untouched nginx → `502` on
  `POST /api/auth/login`, error log: `backend could not be resolved` /
  connection to stale IP.
- **After fix:** compose-recreate changed the backend IP `172.18.0.7 →
  172.18.0.4`; login through the *untouched* frontend returned **200**
  within the 5-second cache window.
- Regression: backend 166/166, frontend lint 0 + 72/72, browser smoke
  23/23 through `:8088`.

**Trade-offs.** Up to 5 s of 502s can remain right after an IP change —
clients must retry (documented); smaller `valid` values reduce the window
at the cost of more DNS queries (negligible here, so 5 s was chosen as a
balance). The fix covers the compose network only; if the stack ever moves
to Swarm/K8s the resolver address changes (127.0.0.11 is Docker-specific —
noted in the config comment). A static `upstream {}` block with `resolve`
was rejected because it requires nginx ≥ 1.27.3 behavior we did not want to
pin the image to.

---

## 8. Prometheus and request correlation IDs

**Problem.** Operations needs metrics (`/actuator/prometheus`) and
request-level tracing, but: (a) the actuator must not be reachable through
the public nginx proxy; (b) Prometheus's bearer token cannot be a JWT the
app issues; (c) Spring Security 7's `BearerTokenAuthenticationFilter`
re-decodes *any* `Authorization` header present, so naively setting a
non-JWT authentication would 401; (d) correlating a user-reported error with
logs requires a stable request id across nginx → Spring.

**Solution.**
- **Exposure:** only `/actuator/health` + `/actuator/info` are public
  (container healthchecks); everything else including `metrics` and
  `prometheus` is ADMIN-only. nginx does not proxy `/actuator/**` at all —
  scrape traffic stays on the compose network.
- **Scrape token:** `ActuatorScrapeTokenFilter` runs *before* the bearer
  filter; on `/actuator/prometheus` with a constant-time match against the
  file-based token (`OPSSPHERE_ACTUATOR_SCRAPE_TOKEN_FILE`, a gitignored
  compose secret) it sets a `JwtAuthenticationToken` (role ADMIN) **and**
  wraps the request so the downstream bearer filter never sees the header
  (`ScrapeTokenRequest` masks `Authorization`/`getHeaders`/`getHeaderNames`
  — this was required after reading Spring Security 7's
  `doFilterInternal`, which has no existing-auth short-circuit). Blank
  config = no-op (ADMIN JWT path only); configured-but-missing file fails
  startup fast.
- **Correlation:** `CorrelationIdFilter` accepts a validated
  `X-Request-Id` or generates a UUID, puts it in MDC and the response;
  nginx forwards `X-Request-Id: $request_id` on proxied calls, so one id
  spans access log → application log line (pattern
  `[%X{requestId:-}]`).

**Code.** `security/ActuatorScrapeTokenFilter.java`,
`common/web/CorrelationIdFilter.java`, `config/SecurityConfig.java`
(filter ordered before `BearerTokenAuthenticationFilter`),
`deploy/prometheus/prometheus.yml` (`authorization.credentials_file`),
`frontend/nginx.conf`.

**Evidence.**
- `ActuatorScrapeTokenFilterTest.validScrapeTokenCanReadPrometheusMetrics`
  (+ negative cases: wrong token → 401, missing token → 401).
- `ActuatorAndCorrelationTest.prometheusEndpointIsAdminOnlyAndServesText`
  and correlation-id echo/propagation tests (8 tests in that class).
- Live container run (monitoring overlay): Prometheus target
  `opssphere-backend` **up**, `up == 1`, 8 JVM metric families flowing;
  direct scrape with token → `200`, without → `401`.
- `docker compose config` shows no host port for backend/db; nginx logs
  show zero `/actuator` proxied requests during the 23-check smoke.

**Trade-offs.** File-based token beats env-var injection (readable in
`docker inspect`) but requires a secret-file mount — rotation means
recreating the compose secret and restarting both sides (documented in
DEPLOYMENT §6). Constant-time comparison prevents timing attacks at the
cost of leaking nothing even under heavy probing. MDC correlation adds one
ThreadLocal set/clear per request — negligible. Grafana dashboards were
deliberately left out (free-tool scope); Prometheus UI on `:9090` is the
v1 story.

---

*See also: `docs/ARCHITECTURE.md` (ADRs 001–007), `docs/API.md`,
`docs/SECURITY_REVIEW.md`, `docs/DEPLOYMENT.md`.*
