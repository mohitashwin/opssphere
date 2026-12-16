# OpsSphere — Project Walkthrough

A scripted tour of the running application: a 30-second pitch, a 2-minute
recruiter demo, a 5-minute technical demo, and a map from every demo step
to the code behind it.

**Start the app first (Docker, recommended):**

```powershell
docker compose up -d --build
# optional demo data (24 incidents): $env:OPSSPHERE_DEMO_DATA_ENABLED = "true"; docker compose up -d
```

- UI: `http://localhost:8088` · Backend health: `http://localhost:8088/actuator/health`
- Demo accounts (password `DevPass!2026`, one role each):
  `admin@opssphere.local` · `engineer1@opssphere.local` · `employee1@opssphere.local`

---

## 1. The 30-second introduction (say this out loud)

> "OpsSphere is an IT incident-management system — think Jira Service Desk
> in miniature — built for a help-desk team. Employees raise tickets,
> engineers work them through a **typed workflow**
> (open → assigned → in progress → resolved → closed), and every ticket
> carries an **SLA deadline with a pause-on-reopen rule** and immutable
> evidence when it's breached. It's a full-stack app: React 19 + Vite on the
> front, Spring Boot 4.2 on the back, PostgreSQL with Flyway migrations,
> Prometheus metrics, and it ships as a Docker stack with an nginx reverse
> proxy. The interesting parts aren't the CRUD — they're the concurrency
> guarantees: atomic ticket numbering, idempotent creates, last-admin
> protection, refresh-token rotation with reuse detection, and a documented
> fix for an nginx stale-DNS 502 bug I found and reproduced during
> containerization."

---

## 2. The 2-minute recruiter demo (click path)

Open `http://localhost:8088` — keep this to **one browser, one role at a
time**, narrating as you go. Reference screenshots in `docs/screenshots/`
if you can't run the stack live.

| Time | You do | You say | Screenshot |
|---|---|---|---|
| 0:00 | Log in as `admin@opssphere.local` | "Three roles — admin, engineer, employee — with the permission matrix enforced server-side; the UI only hides what the API already refuses." | `01-login.png` |
| 0:20 | Land on the dashboard | "Role-scoped analytics: counts, 14-day trend, upcoming/overdue deadlines — all resolved in SQL, not in Java memory." | `02-dashboard-admin.png`, `08-dashboard-dark.png` (theme), `09-incidents-mobile.png` (responsive) |
| 0:40 | Open **Incidents**, filter by status/priority, search a ticket number | "One list query with whitelisted sort keys, pagination envelope, indexed filters — no N+1." | `05-incidents-list.png`, `06-incidents-filtered.png` |
| 1:00 | Open one incident | "The ticket shows its SLA countdown, original vs effective deadline, reporter/assignee, and a full append-only history — status changes, assignments, comments, every audit event." | `03-incident-detail.png`, `04-incident-assigned.png`, `04b-incident-resolved.png` |
| 1:25 | **Admin → Users** | "User management: create, enable/disable, replace roles. Watch this — demoting the last admin is rejected." (try it) | `07-admin-users.png` |
| 1:45 | **Admin → SLA policies** | "Per-priority targets set by an admin; edits never rewrite deadlines on existing tickets — snapshots at creation." | `12-admin-sla.png` |
| 1:55 | **Admin → Audit logs** | "Read-only audit trail — the API has no endpoint that can modify it. Filterable, paginated." | `13-admin-audit.png` |

**If asked "what's different from a tutorial project":** point at
`docs/ENGINEERING_CASE_STUDIES.md` — eight case studies with real test
names and measured numbers (atomic ticket counters, idempotency crash
windows, the advisory-lock last-admin guard, the nginx stale-DNS fix).

---

## 3. The 5-minute technical demo (for engineers)

Run this as a **story with four acts**; each act ends with evidence.

### Act 1 — Auth in 40 s (0:00–0:40)

1. Log in as `employee1@opssphere.local`. Open DevTools → Network: the
   response sets an **`HttpOnly; SameSite=Strict` refresh cookie** on
   `/api/auth`; the 15-min JWT stays in memory (`localStorage` is empty —
   check Application tab).
2. Say: *"Access token in memory only, refresh token hashed in the DB and
   rotated on every refresh; presenting a rotated cookie revokes the whole
   family — `REFRESH_TOKEN_REUSE`."*
3. Bonus: `curl` a refresh without `X-Requested-With` → `403
   CSRF_HEADER_REQUIRED`.

### Act 2 — The workflow, end to end (0:40–2:20)

1. As **employee**: **Incidents → New** — create a ticket
   (`INC-YYYYMMDD-NNNN` appears with SLA deadlines from the policy table).
   Say: *"ticket number comes from an atomic per-day counter — row lock,
   never reused even after deletion; `TicketGenerationTest`
   hammers it with concurrent creators."*
2. Re-submit the same request with an `Idempotency-Key` (or mention it):
   *"unique key + fingerprint — the second identical request replays the
   first response instead of creating a duplicate."*
3. As **admin** (second browser/profile): assign it → the engineer now
   sees it. Say: *"visibility is SQL-side: employee sees own reports,
   engineer sees assigned, admin sees all — out-of-scope reads return 404,
   not 403, so nothing leaks."*
4. As **engineer**: **Start work** (T3) → **Resolve** with a note (T4).
   Watch the status chips move. Say: *"every transition is validated
   server-side against a typed table — wrong actor → 403, wrong edge →
   `INVALID_TRANSITION`, stale edit → optimistic-lock `409`."*

### Act 3 — SLA that survives reopen (2:20–3:30)

1. On the resolved ticket, show the countdown and the history entry.
   Say: *"deadline is a snapshot at creation; resolving late writes a
   `RESOLVED_LATE` breach row **in the same transaction** as the
   transition — evidence exists even if the monitor never runs."*
2. Reopen it (admin, or employee within the 72-h window): the deadline
   **moves forward** by the time spent resolved and `sla_cycle` increments.
   *"Resolved time never eats the engineer's window — that's the
   pause-on-reopen rule, tested in `SlaBreachTest`."*
3. Point at **Admin → Audit** (or `SLA_BREACHED` entries) — every state
   change has an immutable actor record.

### Act 4 — Operations story (3:30–4:40)

1. `curl http://localhost:8088/actuator/health` (public, that's how
   Docker healthchecks work) then
   `curl http://localhost:8088/actuator/prometheus` → **401**. Add the
   scrape token from `deploy/prometheus/.env` → 200 metrics. *"Metrics are
   network-scoped: nginx never proxies `/actuator`, and the Prometheus
   bearer is a file-mounted secret, not a JWT — with a request wrapper so
   Spring Security's bearer filter doesn't 401 it."*
2. Show a log line with `[<requestId>]` and send `X-Request-Id: demo-123`
   to see it echoed — *"one correlation id from nginx access log to app
   log."*
3. Mention Prometheus (if the monitoring overlay is up): target `up`,
   JVM families flowing.

### The bug story (use if asked about debugging — 4:40–5:00)

> "During containerization I hit a 502 where **all four containers were
> healthy**. Root cause: nginx resolves `proxy_pass http://backend:8080`
> once at startup, so a recreated backend (new IP) left nginx proxying to a
> dead address. I reproduced it deterministically, fixed it with Docker's
> embedded DNS (`resolver 127.0.0.11 valid=5s` + variable `proxy_pass`),
> and proved the fix by recreating the backend (`172.18.0.7 → .4`) and
> getting a 200 through the untouched frontend. Full write-up in
> `docs/DEPLOYMENT.md` §11 and case study 7."

---

## 4. Code locations map

| Demo step | Code |
|---|---|
| Login / JWT / refresh cookie | `backend/.../auth/AuthController.java`, `auth/RefreshTokenService.java`, `security/JwtService.java` |
| Login rate limit (5/15 min) | `security/LoginRateLimiter.java` |
| Route guards, role-based UI hiding | `frontend/src/routes/guards.tsx`, `App.tsx` |
| Lazy routes (code splitting) | `frontend/src/App.tsx:14-22` |
| Create incident + idempotency | `backend/.../incident/IncidentController.java`, `idempotency/IdempotencyService.java` |
| Atomic ticket numbers | `backend/.../incident/TicketNumberGenerator.java`, `db/migration/V9__ticket_counters.sql` |
| List/search/pagination | `incident/IncidentController` + `IncidentSearchRepositoryImpl` (SQL-side) |
| Workflow transitions T1–T7 | `incident/IncidentService.java:291-422` |
| Visibility scoping (404-not-403) | `incident/IncidentService` scope checks + `SecurityConfig` |
| SLA snapshot + pause-on-reopen | `IncidentService` (T4/T5/T7), `sla/` package |
| Breach monitor (60 s sweep) | `sla/SlaMonitorScheduler.java`, `db/migration/V7__add_sla_breaches.sql` |
| Last-admin advisory lock | `user/UserService.java:88-141` (`lockLastAdminCheck`) |
| Analytics (SQL aggregation) | `analytics/AnalyticsController.java` |
| Append-only audit | `audit/AuditController.java` (GET only) |
| Correlation id | `common/web/CorrelationIdFilter.java:35` |
| Scrape-token wrapper | `security/ActuatorScrapeTokenFilter.java` |
| nginx proxy + stale-DNS fix | `frontend/nginx.conf` |
| Docker stack / healthchecks | `docker-compose.yml`, `Dockerfile`s |
| CI (four jobs green on GitHub, run 49831470853) | `.github/workflows/ci.yml` |

---

## 5. Evidence you can cite on the spot

| Claim | Where it's proven |
|---|---|
| 166 backend tests green | `cd backend; mvnw test` (needs root `.env` — see README Testing) |
| 72 frontend tests + lint 0 | `cd frontend; npm.cmd test; npm.cmd run lint` |
| 23 browser checks green | `npm.cmd run smoke` against `http://localhost:8088` |
| OWASP dependency scan | `mvnw dependency-check:check` — 2 documented, suppressed CVEs (swagger-ui DOMPurify) |
| Clean-checkout → running stack | README Quick start, verified Phase 9 (clone → `docker compose up`) |
| Screenshots are real captures | `docs/screenshots/` (14 PNGs) + `smoke-report.json` |
