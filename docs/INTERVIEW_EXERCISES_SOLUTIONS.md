# OpsSphere — Exercise Solutions (Phase 10)

**Open this only after attempting `INTERVIEW_EXERCISES.md`.**
Reference solutions — alternative approaches are fine if they meet the
acceptance criteria.

---

## Solution 1 — `assertAllowed` extraction

```java
private static final Map<IncidentStatus, Set<IncidentStatus>> ALLOWED = Map.of(
    IncidentStatus.OPEN,        EnumSet.of(IncidentStatus.ASSIGNED),
    IncidentStatus.ASSIGNED,    EnumSet.of(IncidentStatus.OPEN, IncidentStatus.IN_PROGRESS),
    IncidentStatus.IN_PROGRESS, EnumSet.of(IncidentStatus.RESOLVED),
    IncidentStatus.RESOLVED,    EnumSet.of(IncidentStatus.IN_PROGRESS, IncidentStatus.CLOSED),
    IncidentStatus.CLOSED,      EnumSet.of(IncidentStatus.IN_PROGRESS));

static void assertAllowed(IncidentStatus from, IncidentStatus to) {
    if (from == null || to == null) throw new IllegalArgumentException("from/to must not be null");
    Set<IncidentStatus> targets = ALLOWED.get(from);
    if (targets == null || !targets.contains(to)) {
        throw ApiException.conflict("INVALID_TRANSITION",
            "Transition " + from + " -> " + to + " is not allowed");
    }
}
```

Tests: one `@ParameterizedTest` over allowed pairs (no throw) + invalid
pairs (code == INVALID_TRANSITION) + two null tests expecting
`IllegalArgumentException`. `transition()` calls
`assertAllowed(incident.getStatus(), request.to())` before any mutation —
the 9 `IncidentStateMachineTest` tests remain green because behavior is
identical (T1 ADMIN-only check stays in the switch: `assertAllowed` only
answers *shape*, the switch answers *who*).

---

## Solution 2 — comment-edit endpoint

Signature sketch: `PATCH /api/incidents/{ticket}/comments/{id}` →
`UpdateCommentRequest(@NotBlank String body, Long expectedVersion?)`.

Service rules in order: (1) load comment joined to incident scope → 404 if
outside caller's visibility (mirror `IncidentService` scope check);
(2) `author == principal || ADMIN` else 403 `FORBIDDEN`; (3)
`now - createdAt > 15 min` → 409 `CONFLICT` ("edit window expired"); (4)
blank body → 400 `VALIDATION_ERROR` with fieldErrors; (5) update +
`auditService.record(COMMENT_EDITED, ...)` in one transaction; version
bump → 409 on stale `expectedVersion`.

Tests (MockMvc, modeled on `IncidentUpdateAssignTest`): happy path 200 +
body updated + audit row; author-vs-stranger 403; admin 200; expired 409
(clock injection like `SlaBreachTest`); scope 404; blank 400. UI: edit
pencil only when `comment.authorId === me.id || admin` — with the comment
that UI is not security.

---

## Solution 3 — breached-incident SQL

```sql
SELECT i.ticket_number,
       i.title,
       i.priority,
       COALESCE(u.first_name || ' ' || u.last_name, '—') AS assignee,
       round(EXTRACT(EPOCH FROM (now() - i.sla_deadline)) / 3600.0, 1) AS hours_overdue,
       COUNT(sb.id) AS breach_rows
FROM incidents i
LEFT JOIN users u ON u.id = i.assignee_id
LEFT JOIN sla_breaches sb ON sb.incident_id = i.id AND sb.cycle = i.sla_cycle
WHERE i.status NOT IN ('RESOLVED', 'CLOSED')
  AND i.sla_deadline < now()
GROUP BY i.id, u.id
ORDER BY i.sla_deadline ASC;
```

Why it meets the criteria: WHERE hits `sla_deadline` (indexed per
DATABASE_DESIGN §5) + status; LEFT JOIN keeps unassigned (`COALESCE` →
`—`) and zero-breach incidents (COUNT → 0 via LEFT); `sb.cycle =
i.sla_cycle` counts only the CURRENT cycle's breaches (matches
`insertIfAbsent` semantics); no `SELECT *`. Role scoping is applied by the
repository layer on top (ADMIN = no extra predicate; engineer/employee add
visibility predicates like `IncidentSearchRepositoryImpl`).

---

## Solution 4 — atomic boosts

```java
int updated = jdbcTemplate.update(
    "UPDATE user_boosts SET boosts_used = boosts_used + 1 "
  + "WHERE user_id = ? AND boosts_used < 3", id);
boolean granted = updated == 1;
```

Why correct: the UPDATE takes the row lock and re-evaluates
`boosts_used < 3` on the current row version; concurrent transactions
serialize on that lock, so the fourth sees `boosts_used = 3` and matches
0 rows. Single statement → no interleaving window; alternative is a CHECK
constraint `(boosts_used <= 3)` + `ON CONFLICT DO NOTHING` on a separate
grants table. Test: latch two threads; assert
`countTrue(granted) <= 3` over 10 iterations and exactly 3 when N ≥ 3 —
this fails on the naive read-then-write (both read 2, both write 3 → 4
grants possible... actually naive writes `used+1` so both write 3 → one
boost lost; assert BOTH "never exceeds 3" AND "never loses a grant").

---

## Solution 5 — rate limiter tests

Read `LoginRateLimiterTest` first — the class already exists with 5 tests;
the exercise is extending it. Key additions:

```java
@Test void sixthFailureWithinWindowIsBlocked() { ... 5 failures ok, 6th blocked ... }
@Test void successResetsCounter() { ... 3 failures, success, then 5 more allowed ... }
@Test void countersAreIsolatedPerEmail() { ... email A exhausted, email B unaffected ... }
@Test void windowExpiresUsingInjectedClock() {
    Clock fixed = Clock.fixed(Instant.now(), ZoneOffset.UTC);
    // if LoginRateLimiter has no Clock ctor: add one — package-private,
    // default ctor delegates to Clock.systemUTC(). Legit test seam.
    ...
    Clock later = Clock.fixed(fixed.instant().plus(16, ChronoUnit.MINUTES), ZoneOffset.UTC);
    // re-query limiter with later clock → allowed again
}
```

No `Thread.sleep`: the window is computed against the injected clock.
If the real class hardcodes `Instant.now()`, the class change (Clock
seam) is part of the deliverable and you explain why constructor injection
beats a static mock.

---

## Solution 6 — form input loss

**Bug:** `setTitle('')` in the catch clears user input on ANY failure —
the user loses work precisely when they need to retry.

**Fix (≤ 5 lines):** delete the reset line; set field-level errors from
`err.fieldErrors` when present; keep the toast from `apiClient`:

```tsx
} catch (err) {
  setError(err.message)
  setFieldErrors(err.fieldErrors ?? [])   // maps to <FieldError> under inputs
}
```

(a) 400 + fieldErrors → render each `fieldErrors[]` under its input (the
repo already has this pattern in `IncidentCreatePage` tests: "field-level
display"); title stays typed. (b) 409 `IDEMPOTENCY_IN_PROGRESS` → toast
"duplicate request in flight" + keep form; do NOT auto-resubmit (would
compound). (c) timeout (`AbortSignal` 15 s) → toast "network timeout,
check connection" + form intact; retry button optional. Principle: **input
is only cleared on success navigation, never on error paths.**

---

## Solution 7 — runbook

1. `docker compose ps` — is backend status actually `healthy`? If
   unhealthy/restarting → `docker compose logs backend` (boot failure:
   missing env, DB not ready).
2. `docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}'
   opssphere-backend-1` → note IP.
3. `docker exec opssphere-frontend-1 nginx -T 2>/dev/null | grep -E 'resolver|proxy_pass'`
   → if `proxy_pass http://backend:8080;` literal and no resolver →
   **stale-DNS bug** (our historical defect): nginx resolved `backend` at
   startup; container recreated → new IP → 502 while healthcheck (inside
   the backend container) passes. Fix already in repo: `resolver
   127.0.0.11 valid=5s` + `set $backend_upstream ...; proxy_pass
   $backend_upstream;`.
4. `docker logs opssphere-frontend-1 --tail 20` → `connect() failed ...
   while connecting to upstream` + the dead IP confirms (b).
5. Distinguish (c): `docker network inspect opssphere_default` → backend
   must be on the same network with alias `backend` (compose service name
   = DNS name; `docker network connect` without `--alias` breaks it).

**Why healthy ≠ working:** the healthcheck runs INSIDE the backend
container (its own JVM answers 200 on 8080); nginx's view is a separate
network client with its own cached resolution. The two can disagree until
the resolver cache (≤ 5 s) expires.

---

## Solution 8 — flaws in `/api/v1/search`

1. **Client-controlled privilege flag:** `adminMode` lets any caller ask
   for `findAll()` — authorization must derive from the JWT (see
   `AnalyticsController`: scope from principal, `@PreAuthorize` for
   admin-only).
2. **Returns JPA entities:** response shape follows the entity (ids,
   lazy fields, future columns leak); use DTOs (`IncidentSummary` record).
3. **No visibility scoping:** even without `adminMode`, results ignore
   engineer/employee scope — same 404-not-403 rule as
   `IncidentService`.
4. **Unbounded results:** no pagination → memory/DoS; use the
   `page/size` envelope (ADR-005), clamp size.
5. **Input limits:** `q` unbounded (and `LIKE '%q%'` on huge tables) —
   cap length, escape `%`/`_`, consider `ILIKE` with indexed pattern or
   full-text later.
6. (Bonus) **Error/info leaks:** raw repository exceptions can reveal
   schema; map through the error contract (`ApiException` → structured
   body).

Corrected signature: `GET /api/incidents?search=&page=&size=` returning
`PageResponse<IncidentSummary>` — i.e., extend the existing list endpoint
rather than adding a second search API.

---

## Solution 9 — replay headers, mismatch path, stale window

**(a)** Keep the original status (201 on first and replay — clients that
don't know about idempotency see a normal create) and add
`Idempotency-Key` echo + `Idempotency-Replayed: true` on replays. Status
alone can't distinguish (201==201); a header is additive and cache-safe.
Document both in `docs/API.md` (this is a design answer — the current
implementation replays status+body without the extra header; adding it is
a small follow-up).

**(b)** Pseudo-code (matches `IdempotencyService`):

```
row = find(user, operation, key)
if row.status == COMPLETED:
    if sha256(canonical(payload)) == row.fingerprint: replay(row)
    else:
        audit(WARN, IDEMPOTENCY_PAYLOAD_MISMATCH, user, key)   // no stack, no payload
        throw 409 IDEMPOTENCY_PAYLOAD_MISMATCH                 // claim untouched
```

No business write, original claim preserved (another retry with payload A
still replays). Metric: mismatch is a client bug signal — log + optional
counter `opssphere.idempotency.payload_mismatch` (the repo logs; counters
exist for claims/stale_claims).

**(c)** Documented in `docs/API.md` §6: a crash inside the window leaves
`PROCESSING` up to `processing-timeout-seconds` (300 s); retries receive
`409 IDEMPOTENCY_IN_PROGRESS` until the sweep reclaims it — and **because
the reclaim re-executes the request, a retry after recovery can create a
duplicate if the original business TX committed (duplicate execution is
not impossible; the outbox pattern is the fix)**. Counter
`opssphere.idempotency.stale_claims` tells operators it happened; the API
answers the *client* with 409 + a retry-after message in the meantime.

---

## Solution 10 — nginx checklist vs repo file

Teammate's block vs `frontend/nginx.conf`:

1. **DNS:** literal `http://backend:8080/api/` = resolve-once → stale-IP
   502 after recreation. Repo: `resolver 127.0.0.11 valid=5s ipv6=off;`
   `resolver_timeout 5s;` + `set $backend_upstream http://backend:8080;`
   `proxy_pass $backend_upstream;` (variable → per-request resolution;
   no URI part on variable proxy_pass preserves the original request URI).
2. **Correlation:** missing `proxy_set_header X-Request-Id $request_id;`
   — without it, `CorrelationIdFilter` generates a NEW id and the access
   log can't be joined to app logs.
3. **Must not proxy:** teammate's `location /api/` is fine, but ensure no
   `location /actuator` exists — metrics stay on the private network
   (only health/info are public *inside* the backend network for
   Docker healthchecks; nothing proxied through nginx).
4. **Security headers:** repo also sets CSP (`frame-ancestors 'none'`),
   `X-Content-Type-Options`, `Referrer-Policy`, etc. at server level —
   copy those (they live above the location block).
5. **WebSockets:** app uses plain request/response — `Upgrade` headers
   unnecessary; don't add unneeded surface.
6. **Host header:** `proxy_set_header Host $host` present in both; keep
   `X-Forwarded-For`/`X-Forwarded-Proto` for correct scheme in redirects.

Result: happy path identical; after `docker compose up -d --build` with a
recreated backend, login succeeds within ≤ 5 s (verified in Phase 8:
IP change `.7→.4` → 200 through untouched frontend).

---

*Back to `INTERVIEW_EXERCISES.md` for the next exercise.*
