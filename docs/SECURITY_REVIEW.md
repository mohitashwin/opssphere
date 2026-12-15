# OpsSphere Security Review — Phase 7

Date: 2026-12-15 · Scope: full application (Spring Boot 4.2.0 backend, React SPA frontend, PostgreSQL) · Method: OWASP Top Ten / ASVS-inspired checklist verified against tests, code inspection and live endpoint probes. Every item below reflects an actual check performed in this phase; nothing is inferred.

## Checklist (pass/fail per item)

### Access control

| # | Item | Result | Evidence |
|---|------|--------|----------|
| 1 | IDOR on detail endpoints (GET detail/history/comments, transitions, assign) | **PASS** | `IncidentVisibilityTest` — out-of-scope detail → 404 (indistinguishable from missing); `IncidentUpdateAssignTest` same rule for mutations; `IncidentLifecycleTest:210` engineer without visibility → 404; browser smoke check "employee does not see admin's unrelated incidents" (server-side scope) |
| 2 | Role × endpoint authorization matrix | **PASS** | `AdminAuthorizationTest` (ADMIN-only endpoints), `/api/admin/**` → ADMIN in `SecurityConfig`, `RequireRole` route guards, `RoleChangeEffectivenessTest` (dual-role scope + stale-role behaviour) |
| 3 | Last-admin lockout race | **PASS** | `UserService` takes `pg_advisory_xact_lock` before the enabled-admin count; `LastAdminConcurrencyTest` races two demotions → exactly one succeeds, ≥1 admin remains |
| 4 | Analytics/list scope enforcement | **PASS** | `AnalyticsTest`, `RoleChangeEffectivenessTest` (admin scope ≠ engineer scope), smoke employee-scoped list |

### Authentication & session

| # | Item | Result | Evidence |
|---|------|--------|----------|
| 5 | Login brute-force limiting | **PASS** | 5 attempts / 15 min per `opssphere.security.login.*`; counted in `opssphere.auth.login.failures` metric |
| 6 | Password storage | **PASS** | BCrypt hashes only; no plaintext anywhere in code or DB |
| 7 | Token handling | **PASS** | Access token memory-only (`tokenStore`); refresh is httpOnly + SameSite=Strict rotating cookie (ADR-002); logout clears both |
| 8 | Session restore failure handling | **PASS** | Transient network failure during refresh retries once (1.5 s), definitive 401 → anonymous; `sessionRestore.test.tsx` (3 tests) |
| 9 | Privilege change takes effect | **PASS (documented)** | Role/disabled changes apply after token refresh (≤15 min access-TTL window); `RoleChangeEffectivenessTest` asserts the exact behaviour |

### Injection & input handling

| # | Item | Result | Evidence |
|---|------|--------|----------|
| 10 | Mass assignment | **PASS** | Controllers bind dedicated request records/DTOs only; JPA entities are never request bodies |
| 11 | SQL injection | **PASS** | Spring Data JPQL/parameterised queries only; no string-concatenated SQL in main sources |
| 12 | Bean validation | **PASS** | `jakarta.validation` on request DTOs → 400 `VALIDATION_ERROR` with field errors (frontend tests assert field-level display) |
| 13 | Correlation-ID header injection | **PASS** | `CorrelationIdFilter` accepts `[A-Za-z0-9._-]{1,64}` only, else replaces with UUID; `ActuatorAndCorrelationTest` |

### Cryptography & secrets

| # | Item | Result | Evidence |
|---|------|--------|----------|
| 14 | Secrets outside Git | **PASS** | Real values only in gitignored `.env`; final secret scan of the Phase 7 diff (see §Dependency & secret scans) |
| 15 | JWT secret hygiene | **PASS** | Required via `OPSSPHERE_JWT_SECRET`; startup fails if blank/short; never logged |
| 16 | No credentials in logs | **PASS** | Grep of `src/main/java` for `log.*(password\|token\|secret\|jwt\|authorization)` → 0 matches |

### Platform hardening

| # | Item | Result | Evidence |
|---|------|--------|----------|
| 17 | Actuator attack-surface reduction | **PASS** | Only `health,info,metrics,prometheus` exposed; `/actuator/**` requires ADMIN (health/info public); live probe: metrics/prometheus → 401 anonymous, 200 with ADMIN token |
| 18 | Content-Security-Policy | **PASS** | CSP response header incl. `frame-ancestors 'none'` added in `SecurityConfig` |
| 19 | CORS allow-list | **PASS** | Single configured origin (`OPSSPHERE_CORS_ORIGINS`), explicit method/header allow-list incl. `Idempotency-Key` |
| 20 | Clickjacking / frame embedding | **PASS** | `frame-ancestors 'none'` + `X-Frame-Options`-equivalent via CSP |
| 21 | Idempotency-key abuse | **PASS** | Keys scoped UNIQUE per (user_id, operation, key); payload fingerprint mismatch → 409; in-progress conflict → 409; failed work releases the claim; 24 h TTL + daily cleanup; cross-user replay impossible (per-user uniqueness) |
| 22 | Demo data in production | **PASS (double guard)** | `opssphere.demo-data.enabled` AND `opssphere.env≠production`; live boot with both flags set logged the guard warning and inserted 0 rows |
| 23 | Client request timeouts | **PASS** | `AbortSignal.timeout` 15 s API / 10 s refresh in `services/api.ts` |
| 24 | Error responses | **PASS** | Typed error contract (§7 ARCHITECTURE); unexpected → generic 500, stack only in server log |
| 25 | Optimistic locking | **PASS** | JPA `@Version` → 409 `CONFLICT` on stale writes (IncidentEditPage re-seeds the form on refetch) |

### Logging & audit

| # | Item | Result | Evidence |
|---|------|--------|----------|
| 26 | Security audit trail | **PASS** | Append-only `audit_logs` (login, role change, transitions, demo seed) — ADMIN-only read API |
| 27 | Log injection / correlation | **PASS** | Sanitised correlation ID into MDC pattern `[%X{requestId:-}]` |

## Dependency & secret scans (actual results)

- `npm audit` (frontend): **0 vulnerabilities** (exit 0, 2026-12-15).
- `./mvnw dependency:analyze` (backend): clean — no used-undeclared / unused-declared warnings (exit 0).
- `./mvnw dependency:check`: **goal does not exist** in maven-dependency-plugin 3.11.0 (available goals listed by Maven; `check` is not among them — the roadmap's suggested command predates the plugin's goal set).
- One-off `org.owasp:dependency-check-maven:12.1.8:check` was attempted; the first-run NVD database bootstrap exceeded the 15-minute command budget and was aborted (no report produced). Re-run command for a full CVE report:
  `./mvnw org.owasp:dependency-check-maven:12.1.8:check -DfailBuildOnCVSS=7 -Dformat=HTML`
  This is recorded as a known limitation — no CVE claim is made either way.
- Secret scan of the Phase 7 working tree: **0 matches** for `OPSSPHERE_JWT_SECRET`, `PGPASSWORD`, `DevPass`, private keys, or raw `.env` content outside `.env.example` (see closeout for the exact command and output).

## Findings fixed in this phase

1. Actuator `metrics`/`prometheus` were reachable with only authentication → now ADMIN-only; verified live (401 anonymous).
2. No CSP header → added (incl. `frame-ancestors 'none'`).
3. Ticket generation was vulnerable to a concurrent-transaction collision → atomic `ticket_counters` upsert (`V9`), concurrency test.
4. Create-endpoint retries could double-file incidents → optional `Idempotency-Key` with server-side claim/replay (`V10`) + frontend key integration.
5. Last-admin demotion race → `pg_advisory_xact_lock` + concurrency test.
6. Demo dataset could run in production → `opssphere.env` double guard, live-verified.
7. Correlation ID accepted arbitrary values → strict charset/length validation + test.
8. Frontend had no request timeouts → `AbortSignal.timeout` (15 s / 10 s).

## Known limitations (honest)

1. **No general API rate limiting** — only login attempts are throttled. Per-token request quotas were deliberately not added (no Redis; single-instance v1). Revisit if exposed to the public internet.
2. **CVE scanning is not automated** — command provided above; requires one-time NVD bootstrap.
3. **Role/disable changes are not retroactive** on unexpired access tokens (≤15 min window) — documented, tested.
4. **Native EventSource SSE remains rejected** for token reasons — see corrected ADR-007 (fetch-based SSE is the viable alternative if ever needed).
