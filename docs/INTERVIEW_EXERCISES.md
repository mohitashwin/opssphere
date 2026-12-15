# OpsSphere — Practical Interview Exercises (Phase 10)

Ten exercises grounded in this codebase. Attempt each **before** opening
`INTERVIEW_EXERCISES_SOLUTIONS.md` — solutions are deliberately in a
separate file. Every exercise names the real files you would touch.

---

## Exercise 1 — Java coding: complete the state machine guard

**Context:** `backend/src/main/java/com/opssphere/incident/IncidentService.java`
validates transitions before applying them (T1–T7). The guard currently
lives inline inside `transition()`.

**Task:** Extract the transition validation into a pure static method:

```java
static void assertAllowed(IncidentStatus from, IncidentStatus to)
```

that throws `ApiException.conflict("INVALID_TRANSITION", ...)` for any
pair not in the allowed set, without touching the database or the caller's
transaction.

- **Expected behavior:** `assertAllowed(OPEN, ASSIGNED)` passes silently;
  `assertAllowed(CLOSED, OPEN)` throws with code `INVALID_TRANSITION`;
  `assertAllowed(OPEN, CLOSED)` throws; null arguments throw
  `IllegalArgumentException` (not ApiException).
- **Acceptance criteria:** all existing `IncidentStateMachineTest` (9 tests)
  still pass after refactoring `transition()` to call your method; the new
  method has at least 4 direct unit tests including the null cases.
- **Hint:** model the allowed pairs as a `Set<EnumSet<...>>` or a
  `Map<IncidentStatus, Set<IncidentStatus>>` built once in a static field.

---

## Exercise 2 — REST API: add a comment-edit endpoint

**Context:** comments are append-only today
(`GET/POST /api/incidents/{ticket}/comments`).

**Task:** design and implement `PATCH /api/incidents/{ticket}/comments/{id}`
allowing an author to edit their own comment body (ADMIN may edit any),
within 15 minutes of creation.

- **Expected behavior:** 200 with updated comment; 403 for non-author
  non-admin; 409 `CONFLICT` after 15 minutes; 404 for comments on
  incidents outside the caller's scope; 400 for blank bodies.
- **Acceptance criteria:** endpoint documented in `docs/API.md`; service
  enforces the rules (UI buttons are not security); at least 5 MockMvc
  tests covering each status; history/audit records an edit event.
- **Hint:** follow the existing DTO pattern (`UpdateIncidentRequest`
  style), reuse `ApiException` helpers, and check how
  `IncidentUpdateAssignTest` structures its given/when/then.

---

## Exercise 3 — SQL: the "breached incidents" query

**Context:** `GET /api/analytics/breached` returns overdue incidents for
the caller's scope.

**Task:** write the SQL (PostgreSQL 17) that returns, for role ADMIN,
every open incident past its effective `sla_deadline`, with incident
ticket, title, priority, assignee name, hours overdue, and the number of
breach rows already recorded — newest breach first.

- **Expected behavior:** one row per incident; incidents with zero breach
  rows still appear (0 count); `hours overdue` computed from `now()`.
- **Acceptance criteria:** uses only indexed columns in WHERE; no
  `SELECT *`; correct NULL handling for unassigned incidents (show
  `'—'`); runs against `docs/DATABASE_DESIGN.md` schema (tables:
  `incidents`, `users`, `sla_breaches`).
- **Hint:** LEFT JOIN `sla_breaches` with `COUNT(*) ... GROUP BY` or a
  lateral subquery; scope filter mirrors `IncidentSearchRepositoryImpl`.

---

## Exercise 4 — Database concurrency: fix the double-spend

**Context:** a new feature grants each user 3 free "priority boosts" per
day. The naive code is:

```java
int used = jdbcTemplate.queryForObject(
    "SELECT boosts_used FROM user_boosts WHERE user_id = ?", Integer.class, id);
if (used < 3) {
    jdbcTemplate.update("UPDATE user_boosts SET boosts_used = used + 1 WHERE user_id = ?", id);
}
```

**Task:** make it correct under concurrent requests without adding locks
the application must remember to release.

- **Expected behavior:** N concurrent requests → exactly `min(N, 3)`
  succeed; never 4.
- **Acceptance criteria:** single-statement or constraint-based solution;
  explain why it serializes; provide a JUnit test using two threads and a
  `CountDownLatch` that would fail on the naive code.
- **Hint:** look at how `TicketNumberGenerator` claims sequence numbers —
  `UPDATE ... WHERE boosts_used < 3` and check the affected row count, or
  a CHECK constraint plus ON CONFLICT.

---

## Exercise 5 — Unit testing: write the test first

**Context:** `security/LoginRateLimiter` allows 5 failures per 15 minutes
per `email|IP`, resets on success.

**Task:** write JUnit tests (no Spring context — it's a plain class) that
prove: (a) 5 failures then the 6th is blocked; (b) success resets the
counter; (c) failures for different emails don't interact; (d) entries
older than 15 minutes expire (use a controllable clock if the class takes
one — if not, say how you'd change the class).

- **Expected behavior:** deterministic, no `Thread.sleep`.
- **Acceptance criteria:** tests compile against the real class; you may
  add a package-private constructor accepting `Clock` — a legitimate
  testability seam; all tests green in < 1 s.
- **Hint:** read `LoginRateLimiterTest` (5 existing tests) and extend it;
  check whether the class already injects a clock.

---

## Exercise 6 — React debugging: the form that loses input

**Context:** `IncidentCreatePage` submits, gets a `409 CONFLICT`, and the
user's typed title/description vanish.

```tsx
const [title, setTitle] = useState('')
async function onSubmit(e) {
  e.preventDefault()
  try {
    await api.post('/incidents', { title, ... })
    navigate('/incidents')
  } catch (err) {
    setError(err.message)
    setTitle('')          // ← suspect line
  }
}
```

**Task:** explain the bug, fix it, and describe what should happen for
(a) 400 validation errors with `fieldErrors`, (b) 409 idempotency
in-progress, (c) network timeout.

- **Expected behavior:** user input never cleared on failure; field errors
  shown next to fields; transient 409 offers a retry without retyping.
- **Acceptance criteria:** fix in ≤ 5 lines; no new dependencies; existing
  `IncidentCreatePage.test.tsx` cases still pass; you can point to the
  repo's error contract (`docs/API.md` §7) for the shapes.
- **Hint:** the repo's `apiClient` maps errors to toasts — check how
  `IncidentEditPage` handles 409 by re-seeding from a refetch.

---

## Exercise 7 — Docker troubleshooting: the healthcheck that lies

**Scenario:** `docker compose ps` shows `backend: healthy`, but
`curl localhost:8088/api/auth/login` returns **502**. Logs:
`connect() failed (111: Connection refused) while connecting to upstream`.

**Task:** write your debugging runbook: the exact commands you'd run, in
order, and what each result would tell you. Then answer: how can the
container be healthy while nginx 502s?

- **Expected behavior:** root cause identified within 5 commands.
- **Acceptance criteria:** runbook distinguishes (a) backend truly down,
  (b) backend up on new IP + stale nginx resolution (our historical bug),
  (c) wrong network/alias; states the permanent fix present in
  `frontend/nginx.conf` and the bounded-staleness guarantee it provides.
- **Hint:** `docker compose ps`, `docker inspect --format '{{range
  .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' <backend>`,
  `docker exec <frontend> nginx -T | grep resolver`, compare with
  `docs/DEPLOYMENT.md` §11.

---

## Exercise 8 — Security reasoning: spot the flaws

**Context:** a teammate proposes this endpoint:

```java
@PostMapping("/api/v1/search")
public List<Incident> search(@RequestParam String q,
                             @RequestParam(defaultValue = "false") boolean adminMode) {
    if (adminMode) return incidentRepository.findAll();
    return incidentRepository.findByTitleContaining(q);
}
```

**Task:** list every security/design flaw (aim for ≥ 5) and rewrite the
signature/behavior correctly.

- **Expected behavior:** after your fix: no mass assignment, no
  privilege flag from the client, scoped results, parameterized queries,
  no entity leakage in JSON.
- **Acceptance criteria:** flaws include at least: client-controlled
  privilege flag; returning JPA entities (over-posting/shape leakage);
  missing authz check; unbounded result set; possible information leak via
  error messages; missing rate/size limits on `q`.
- **Hint:** compare with `AnalyticsController` (scope from JWT,
  `@PreAuthorize`) and `IncidentController` (DTOs, pagination envelope).

---

## Exercise 9 — Idempotency reasoning: design the replay header

**Context:** your idempotent `POST` replays the stored response on retry.

**Task:** (a) which HTTP headers should the replay carry so clients can
detect it (`Idempotency-Replayed: true`? status? both?) and why;
(b) the client sent `Idempotency-Key: K` with payload A, server stored
COMPLETED; now the client sends `K` with payload B — sketch the exact
server-side pseudo-code for the mismatch path, including what is logged
and what metric increments (if any); (c) what does your API tell the
client about the 300 s stale-claim window?

- **Expected behavior:** answers grounded in
  `IdempotencyService.process(...)` behavior.
- **Acceptance criteria:** (a) justifies replay detection without breaking
  normal 201s; (b) matches the repo: `409 IDEMPOTENCY_PAYLOAD_MISMATCH`,
  no business write, fingerprint = SHA-256 of canonical payload;
  (c) points to `docs/API.md` §6 and the `stale_claims` metric.
- **Hint:** read `IdempotencyService` before answering; the mismatch path
  must NOT delete the original claim.

---

## Exercise 10 — nginx config: make it production-grade

**Context:** given this location block from a teammate:

```nginx
location /api/ {
    proxy_pass http://backend:8080/api/;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
}
```

**Task:** list what's wrong or missing for OUR stack (compare with
`frontend/nginx.conf`), including: DNS behavior on container recreation,
cookie/origin implications, security headers, and what must NOT be proxied.

- **Expected behavior:** your version behaves identically to the repo's
  `nginx.conf` for happy paths and survives backend recreation.
- **Acceptance criteria:** mentions (1) literal proxy_pass = one-time
  resolution → needs `resolver 127.0.0.11 valid=5s` + variable
  `proxy_pass`; (2) `X-Request-Id` forwarding for correlation; (3) why
  `/actuator` must never be proxied; (4) existing security headers in the
  repo file; (5) WebSocket/`Upgrade` headers only if the app needed them
  (it doesn't — say so).
- **Hint:** diff your answer against `frontend/nginx.conf` line by line.

---

**Scoring guidance (self-assessment):** exercises 1, 3, 4, 5 are
"write code/SQL" — a strong candidate produces compiling, tested output in
15–20 min each. Exercises 6–10 are design/debugging — strong answers cite
specific repo files and name trade-offs, not just best practices.
