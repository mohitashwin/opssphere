# OpsSphere — API Reference

Verified against the controllers and DTOs in `backend/src/main/java/com/opssphere`
(Phase 9 review). Interactive docs: Swagger UI at
`http://localhost:8080/swagger-ui.html` when `OPSSPHERE_API_DOCS_ENABLED=true`
(local dev only — the container stack publishes no backend port).

## 1. Conventions

- Base path: `/api/...`; JSON request/response bodies (Jackson 3).
- **Authentication:** `Authorization: Bearer <accessToken>` (JWT, HS256,
  default 15-minute TTL). The refresh token never appears in a body — only
  as an `HttpOnly; SameSite=Strict` cookie scoped to `/api/auth`.
- **Correlation:** send `X-Request-Id` (validated) and it is echoed back and
  attached to every log line; otherwise one is generated.
- **CORS:** only origins listed in `OPSSPHERE_CORS_ORIGINS` may send
  credentialed requests; disallowed origins get `403` on POST/PUT/PATCH.
- Path identifiers for incidents are **ticket numbers**
  (`INC-YYYYMMDD-NNNN`), not internal ids.
- Out-of-scope resources return `404` (never `403`) so existence is not
  leaked to unauthorized roles.

## 2. Endpoint inventory

### Authentication — `/api/auth`

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/api/auth/login` | public | rate-limited (default 5 failures / 15 min per email+IP → `429`) |
| POST | `/api/auth/refresh` | public + refresh cookie | requires `X-Requested-With: XMLHttpRequest`; rotates the token |
| POST | `/api/auth/logout` | public + refresh cookie | requires `X-Requested-With`; revokes + clears cookie |
| GET | `/api/auth/me` | bearer | current user profile + roles + `lastLoginAt` |

### Incidents — `/api/incidents` (any authenticated role; visibility scoped server-side)

| Method | Path | Notes |
|---|---|---|
| POST | `/` | create; optional `Idempotency-Key` header → `201` |
| GET | `/` | list with filters, see §4 |
| GET | `/{ticketNumber}` | detail (`404` if not visible to caller) |
| PUT | `/{ticketNumber}` | update title/description/priority/categoryId only |
| PUT | `/{ticketNumber}/assignee` | ADMIN: assign/reassign; `assigneeId: null` unassigns |
| POST | `/{ticketNumber}/transition` | typed workflow, see §5 |
| GET | `/{ticketNumber}/comments` | thread |
| POST | `/{ticketNumber}/comments` | add note/troubleshooting → `201` |
| GET | `/{ticketNumber}/history` | append-only timeline |

### Lookups

| Method | Path | Auth |
|---|---|---|
| GET | `/api/categories` | authenticated |
| GET | `/api/sla-policies` | authenticated (read-only view) |

### Analytics — `/api/analytics` (scope derived from the JWT, never from the client)

| Method | Path | Auth |
|---|---|---|
| GET | `/summary` | authenticated (role-scoped counts) |
| GET | `/trends` | authenticated |
| GET | `/deadlines?horizonHours=24` | authenticated (clamped 1 h – 30 d) |
| GET | `/breached?limit=50` | authenticated |
| GET | `/workload` | **ADMIN only** |

### Admin — `/api/admin/**` (ADMIN only, enforced by the filter chain *and* `@PreAuthorize`)

| Method | Path | Notes |
|---|---|---|
| GET | `/api/admin/users?search=&page=&size=` | paginated |
| POST | `/api/admin/users` | create → `201`; `409 DUPLICATE_EMAIL` |
| PATCH | `/api/admin/users/{id}/enabled` | enable/disable (`409 LAST_ADMIN` guard) |
| PUT | `/api/admin/users/{id}/roles` | replace roles (`409 LAST_ADMIN` guard) |
| PUT | `/api/admin/sla-policies/{id}` | `resolutionMinutes` 1–43200 |
| GET | `/api/admin/audit-logs` | read-only; **no** POST/PATCH/DELETE exists by design |

### Operations

| Method | Path | Auth |
|---|---|---|
| GET | `/actuator/health`, `/actuator/info` | public (Docker healthchecks) |
| GET | `/actuator/**` (metrics, prometheus, …) | ADMIN, or scrape token for `/actuator/prometheus` |
| GET | `/v3/api-docs`, `/swagger-ui.html` | public only while docs are enabled |

## 3. Authentication examples

```http
POST /api/auth/login
Content-Type: application/json

{ "email": "admin@opssphere.local", "password": "DevPass!2026" }
```

```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiJ9...",
  "expiresIn": 900,
  "user": {
    "id": 1, "email": "admin@opssphere.local",
    "firstName": "Ada", "lastName": "Admin",
    "roles": ["ADMIN"]
  }
}
```

`Set-Cookie: opssphere_refresh=...; HttpOnly; SameSite=Strict; Path=/api/auth`
(refresh token; `Secure` when `OPSSPHERE_COOKIE_SECURE=true`).

```http
POST /api/auth/refresh
X-Requested-With: XMLHttpRequest
Cookie: opssphere_refresh=...
```
→ `200` with a new `accessToken` **and** a rotated cookie. Reusing a
previously rotated cookie → `401 REFRESH_TOKEN_REUSE` (the whole token
family is revoked). Missing `X-Requested-With` → `403 CSRF_HEADER_REQUIRED`.

## 4. List / pagination contract

All list endpoints return the same envelope:

```json
{ "content": [ ... ], "page": 0, "size": 20, "totalElements": 42, "totalPages": 3 }
```

`GET /api/incidents` parameters:

| Param | Default | Notes |
|---|---|---|
| `search` | – | case-insensitive match on ticket/title |
| `status`, `priority` | – | enum filters |
| `categoryId`, `assigneeId`, `reporterId` | – | id filters |
| `sort` | `CREATED` | whitelist: `CREATED`, `UPDATED`, `SLA_DEADLINE`, `TICKET`, `PRIORITY` (else `400 INVALID_SORT`) |
| `asc` | `false` | direction |
| `page` | `0` | 0-based |
| `size` | `20` | clamped to max 100 |

Visibility: ADMIN sees all; ENGINEER sees assigned incidents; EMPLOYEE sees
own reports ("My tickets"). Filtering happens in SQL (indexed), never in
Java memory.

Example list row (`content[0]`):

```json
{
  "id": 27, "ticketNumber": "INC-20261215-0003",
  "title": "Laptop will not boot", "status": "ASSIGNED", "priority": "HIGH",
  "categoryId": 1, "categoryName": "Hardware",
  "reporterId": 3, "reporterName": "Emma Employee",
  "assigneeId": 2, "assigneeName": "Eddie Engineer",
  "slaDeadline": "2026-12-15T12:00:00Z",
  "originalSlaDeadline": "2026-12-15T12:00:00Z",
  "createdAt": "2026-12-15T08:00:00Z", "updatedAt": "2026-12-15T08:30:00Z",
  "version": 3
}
```

## 5. Incident creation, updates and transitions

### Create (with idempotency)

```http
POST /api/incidents
Authorization: Bearer <token>
Idempotency-Key: 6f1c9e2a-3b7d-4c1e-9a55-0f2c8d7e4b11
Content-Type: application/json

{ "title": "VPN drops every 10 minutes",
  "description": "Since this morning the VPN disconnects repeatedly.",
  "priority": "HIGH", "categoryId": 2 }
```
→ `201` with the full `IncidentDetail` (ticket number, SLA deadlines,
`version`).

`UpdateIncidentRequest` accepts **only** `title`, `description`,
`priority`, `categoryId`, `expectedVersion` — reporter/assignee/status/SLA
fields are rejected by construction (mass-assignment prevention).

### Workflow transitions

`POST /api/incidents/{ticketNumber}/transition`
body: `{ "to": "...", "assigneeId": ..., "resolutionNote": "...", "expectedVersion": ... }`

| # | Transition | Who | Extra rules |
|---|---|---|---|
| T1 | `OPEN → ASSIGNED` | ADMIN | `assigneeId` required (enabled ENGINEER/ADMIN) |
| T2 | `ASSIGNED → OPEN` | ADMIN | unassigns |
| T3 | `ASSIGNED → IN_PROGRESS` | assigned actor | "start work" |
| T4 | `IN_PROGRESS → RESOLVED` | assigned actor | `resolutionNote` required; if past the deadline a `RESOLVED_LATE` breach is recorded atomically |
| T5 | `RESOLVED → IN_PROGRESS` | ADMIN anytime, EMPLOYEE own within reopen window (72 h) | reopen: `sla_deadline += (now − resolved_at)`, `sla_cycle++` |
| T6 | `RESOLVED → CLOSED` | ADMIN | sets `closed_at` |
| T7 | `CLOSED → IN_PROGRESS` | ADMIN | clears assignee, shifts SLA, `sla_cycle++` |

Any other pair → `409 INVALID_TRANSITION`. Stale `expectedVersion` →
`409 CONFLICT` (optimistic locking). Wrong actor → `403 FORBIDDEN`;
incident outside the caller's scope → `404 NOT_FOUND`.

## 6. Idempotency behavior (`POST /api/incidents` only)

With an `Idempotency-Key` header (≤ 100 chars):

1. **Claim:** insert a `PROCESSING` row — the `UNIQUE (user, operation, key)`
   constraint lets exactly one concurrent request win.
2. **Winner:** runs the business work, stores `COMPLETED` + status + body.
3. **Loser / retry:**
   - row `COMPLETED` + same SHA-256 payload fingerprint → **replay** the
     stored body with the original status (`201`), no second ticket;
   - row `COMPLETED` + different fingerprint → `409 IDEMPOTENCY_PAYLOAD_MISMATCH`;
   - row `PROCESSING` (fresh) → `409 IDEMPOTENCY_IN_PROGRESS`;
   - row `PROCESSING` older than 300 s → treated as abandoned, reclaimed,
     request re-executed (counter `opssphere.idempotency.stale_claims`);
   - expired row (> 24 h) → `409 IDEMPOTENCY_EXPIRED` after sweep.
4. Key longer than 100 chars → `400 IDEMPOTENCY_KEY_TOO_LONG`.
5. **No header → plain execution** (backward compatible).

Known limitation: a crash between the business commit and the replay-row
write leaves `PROCESSING` until the stale timeout — retries in that window
get `409`. **After the stale-claim reclaim, a retry re-executes the
business work, so a duplicate incident can be created in that scenario**;
duplicate execution is not impossible. Exactly-once would require the
replay row to commit in the same transaction as the business row (outbox
pattern). See `docs/ENGINEERING_CASE_STUDIES.md` §2.

## 7. Error contract

Every error uses one shape (`ApiError`):

```json
{ "timestamp": "2026-12-15T10:00:00Z", "status": 409, "error": "Conflict",
  "code": "INVALID_TRANSITION", "message": "Transition CLOSED -> IN_PROGRESS is not allowed",
  "path": "/api/incidents/INC-20261215-0003/transition",
  "fieldErrors": [] }
```

| HTTP | Code | Meaning |
|---|---|---|
| 400 | `VALIDATION_ERROR` | bean-validation failure (`fieldErrors[]` populated) |
| 400 | `MALFORMED_REQUEST` | unparseable JSON body |
| 400 | `INVALID_ASSIGNEE` / `INVALID_CATEGORY` / `INVALID_STATUS` / `INVALID_SORT` / `INVALID_RANGE` | bad reference or parameter |
| 400 | `IDEMPOTENCY_KEY_TOO_LONG` | key > 100 chars |
| 401 | `INVALID_CREDENTIALS` | wrong email/password |
| 401 | `AUTHENTICATION_FAILED` / `INVALID_TOKEN` | missing/expired/invalid bearer token |
| 401 | `INVALID_REFRESH_TOKEN` / `EXPIRED_REFRESH_TOKEN` / `REFRESH_TOKEN_REUSE` | refresh cookie problems |
| 403 | `ACCOUNT_DISABLED` | disabled user |
| 403 | `FORBIDDEN` | role/ownership denial |
| 403 | `CSRF_HEADER_REQUIRED` | refresh/logout without `X-Requested-With` |
| 404 | `NOT_FOUND` | unknown **or out-of-scope** resource |
| 405 | `METHOD_NOT_ALLOWED` | wrong verb |
| 409 | `INVALID_TRANSITION` | workflow rule violated |
| 409 | `CONFLICT` | stale `expectedVersion` (optimistic lock) |
| 409 | `INCIDENT_NOT_EDITABLE` | edit after resolve/close |
| 409 | `REOPEN_WINDOW_EXPIRED` | employee reopen past 72 h |
| 409 | `LAST_ADMIN` | would leave zero enabled ADMINs |
| 409 | `DUPLICATE_EMAIL` | user create collision |
| 409 | `IDEMPOTENCY_IN_PROGRESS` / `IDEMPOTENCY_PAYLOAD_MISMATCH` / `IDEMPOTENCY_EXPIRED` | idempotency outcomes |
| 429 | `RATE_LIMITED` | login limiter (5 / 15 min per email+IP) |
| 500 | `INTERNAL_ERROR` | unexpected (stack trace only in server log) |

## 8. Rate limiting and abuse controls

- Login: in-memory sliding window per `email|IP` — 5 failures → `429` for
  15 minutes; success resets (state is per-instance, documented limitation).
- Refresh/logout: `SameSite=Strict` cookie + mandatory custom header (a
  cross-site request cannot set the header without failing CORS preflight).
- Idempotency keys, `X-Request-Id` validation and the optimistic-lock
  `version` column bound retry storms at the API edge.

## 9. OpenAPI

`GET /v3/api-docs` returns the OpenAPI 3 document (27 KB at last check);
Swagger UI renders it at `/swagger-ui.html`. Both are disabled in the
production overlay (`OPSSPHERE_API_DOCS_ENABLED=false` → `404`, and the
matching security permits are dropped so anonymous callers get `401`).
