# OpsSphere — Requirements Specification

Version 1.0 — Phase 1 deliverable
Status: Approved for implementation

## 1. Business Problem

Mid-size organizations handle internal IT support through email, spreadsheets or ad-hoc chat messages. This causes lost tickets, no ownership, missed resolution deadlines, no audit trail and no visibility into recurring problems. OpsSphere replaces that chaos with a single system where employees report incidents, engineers resolve them under defined SLA targets, and administrators can assign work, audit every action and analyze operational health.

## 2. Actors and Roles

| Role | Description | Typical user |
|---|---|---|
| ADMIN | Manages users, roles and SLA configuration; oversees all incidents; views analytics and audit logs | IT manager |
| ENGINEER | Works incidents assigned to them: updates status, writes troubleshooting notes, resolves | Support technician |
| EMPLOYEE | Reports incidents, comments on own tickets, tracks progress, reopens eligible resolved tickets | Any staff member |

Authentication identifies a user; authorization decides what that user may do. All authorization is enforced on the server (backend), never only in the UI.

## 3. Permission Matrix

Legend: ● allowed · ○ not allowed · ◐ conditional (conditions stated below)

| Action | ADMIN | ENGINEER | EMPLOYEE |
|---|---|---|---|
| Log in / refresh / log out | ● | ● | ● |
| Create incident | ● | ○ | ● |
| View any incident | ● | ○ | ○ |
| View assigned incidents | ● | ● (assignee only) | ○ |
| View own reported incidents | ● | ● (if reporter) | ● |
| Search/filter incidents (within visible scope) | ● | ● | ○ (own only, via "My tickets") |
| Assign / reassign incident | ● | ○ | ○ |
| Unassign incident (back to Open) | ● | ○ | ○ |
| Move through workflow transitions (see §5) | ● (any valid) | ◐ assigned incidents only | ◐ reopen only (see §5) |
| Add comment | ● | ◐ assigned incidents | ◐ own incidents |
| Add troubleshooting note (internal) | ● | ◐ assigned incidents | ○ |
| Resolve incident | ● | ◐ assigned incidents | ○ |
| Close incident | ● | ○ | ○ |
| Reopen resolved incident | ● (any time) | ○ | ◐ own incident, within reopen window |
| View SLA countdown / deadline on incidents | ● | ● (assigned) | ● (own) |
| View analytics dashboard | ● | ○ (own workload card only, Phase 6 stretch) | ○ |
| View audit logs | ● | ○ | ○ |
| Manage users (create, enable/disable, change roles) | ● | ○ | ○ |
| Configure SLA policies | ● | ○ | ○ |

Rules:

- R1: Every API request is authorized server-side against this matrix. The frontend hides actions the user cannot perform, but hiding is convenience only — the backend is the enforcement point.
- R2: An ENGINEER must never read incidents not assigned to them (including comments and history).
- R3: An EMPLOYEE must never read incidents where they are not the reporter (IDOR prevention).
- R4: Passwords are stored only as strong hashes (BCrypt). No credential, token or hash is ever returned by an API or written to logs.

## 4. Functional Requirements

### 4.1 Authentication and Authorization

- FR-A1: Users log in with email + password; the server validates credentials and issues an access token (short-lived JWT) plus a refresh token (rotating, stored hashed server-side, delivered as httpOnly cookie).
- FR-A2: Passwords are hashed with BCrypt (cost ≥ 10) before storage; plaintext passwords never persist or log.
- FR-A3: Access token carries subject (user id) and roles; protected endpoints require a valid token; role checks follow §3.
- FR-A4: Refresh tokens rotate on every use; a replayed (already-used) refresh token revokes the whole token family and forces re-login.
- FR-A5: Logout revokes the refresh token server-side; the client discards the access token.
- FR-A6: Input on every endpoint is validated (Bean Validation on the backend, form validation on the frontend); invalid input returns structured 400 responses.
- FR-A7: ADMIN can create users, enable/disable accounts and assign roles. Self-escalation is impossible: role changes require ADMIN and cannot grant ADMIN to oneself through a normal user profile endpoint.

### 4.2 Incident Management

- FR-I1: An incident has: generated ticket number (unique, e.g. `INC-20261212-0042` or `INC-000123` — final format decided in Phase 4), title, description, category, priority, reporter, optional assignee, status, SLA deadline, timestamps.
- FR-I2: Priorities: `LOW`, `MEDIUM`, `HIGH`, `CRITICAL`.
- FR-I3: Categories are data-driven (seeded table, ADMIN may manage later): e.g. Hardware, Network, Software, Access & Accounts, Email, Other.
- FR-I4: List endpoints support search (ticket number, title), filter (status, priority, category, assignee, reporter), sort (created, updated, priority, SLA deadline) and pagination (page/size, default size 20, max 100).
- FR-I5: Every incident has an append-only activity history (status changes, assignments, reopens) and a comment thread. History and comments are persisted in PostgreSQL and must remain available after an application restart (no in-memory-only storage).
- FR-I6: Comments are visible per §3; troubleshooting notes are internal (ENGINEER/ADMIN only).

### 4.3 Incident Workflow

- FR-W1: Statuses: `OPEN`, `ASSIGNED`, `IN_PROGRESS`, `RESOLVED`, `CLOSED`.
- FR-W2: Only the transitions in §5 are legal. Any other transition attempt returns HTTP 409 with a descriptive error; the state does not change.
- FR-W3: Assignment moves `OPEN → ASSIGNED`; unassignment moves `ASSIGNED → OPEN`.
- FR-W4: `RESOLVED → IN_PROGRESS` (reopen) is allowed for the reporter within the reopen window (default 72 hours after resolution, constant documented in config) and for ADMIN at any time.
- FR-W5: `CLOSED` is terminal for EMPLOYEE/ENGINEER; ADMIN may reopen `CLOSED → OPEN`.
- FR-W6: Resolving requires a resolution note; assignment requires a valid enabled ENGINEER (or ADMIN) as assignee.
- FR-W7: Status changes are written to incident history with actor and timestamp.

### 4.4 SLA Management

- FR-S1: ADMIN configures one resolution target per priority (in minutes or hours) in SLA policies; defaults seeded: CRITICAL 4h, HIGH 8h, MEDIUM 24h, LOW 72h (calendar hours; business-hours is a documented future improvement).
- FR-S2: On creation, the incident stores `sla_deadline = created_at + target(priority)` (snapshot of the policy applied).
- FR-S3: The API exposes remaining time / overdue flag; the UI shows a live countdown on incident detail and lists.
- FR-S4: An incident is overdue when `now > sla_deadline` and status ∉ {RESOLVED, CLOSED}.
- FR-S5: SLA compliance for a resolved incident: `resolved_at ≤ sla_deadline`.
- FR-S6: Changing a policy affects future incidents only (existing deadlines are not rewritten).
- FR-S7 (reopen, decision C — clock pauses): `sla_deadline` is an *effective* deadline that excludes time spent in `RESOLVED`. On reopen (T5/T7), shift the deadline forward by the exact time resolved: `sla_deadline := sla_deadline + (now − resolved_at)`, then clear `resolved_at`. The immutable `original_sla_deadline` (set at creation, never modified) is retained for reporting. The SLA clock therefore only runs while the incident is open (OPEN/ASSIGNED/IN_PROGRESS).

### 4.5 Analytics Dashboard (ADMIN)

All values computed from live database queries — no hardcoded numbers.

| Metric | Definition |
|---|---|
| Total incidents | `COUNT(*)` (optionally within date range) |
| Open incidents | status ∈ {OPEN, ASSIGNED, IN_PROGRESS} |
| Resolved incidents | status ∈ {RESOLVED, CLOSED} |
| Open critical incidents | priority = CRITICAL and open |
| Avg resolution time | `AVG(resolved_at - created_at)` over resolved incidents in range |
| SLA compliance rate | resolved-in-time / resolved with deadline, in range (percent) |
| Incident trends | count grouped by day (or week) over range |
| Category distribution | count grouped by category |
| Engineer workload | open incidents grouped by assignee |

- FR-D1: Dashboard returns one aggregate payload for the default range (last 30 days) plus drill-down endpoints (trends, distribution, workload) with configurable range.
- FR-D2: Empty ranges return zeros/empty arrays, never errors.

### 4.6 Audit Logging

- FR-L1: The following actions create an audit record: login success/failure (failure without password), incident create, assign/unassign, status change, resolve, reopen, close, comment add, user create/update/role change/enable-disable, SLA policy update.
- FR-L2: Each audit record: actor (or SYSTEM), action, entity type + id, timestamp, human-readable details, optional IP.
- FR-L3: Audit records are append-only (no update/delete API); ADMIN views them with filter by action, actor, date and pagination.

## 5. Workflow State Machine

```text
            assign                start work            resolve
  OPEN ──────────────► ASSIGNED ──────────────► IN_PROGRESS ──────────────► RESOLVED
   ▲                      │                                                  │
   │     unassign         │                                                  │ close
   │                      │                                                  ▼
   └──────────────────────┘                                                CLOSED
                                                                         ▲    │
                                    reopen (ADMIN, any time)             │    │ reopen (ADMIN only)
   OPEN ◄─────────────────────────────────────────────────────────────────┘    │
   (reporter, within 72h reopen window: RESOLVED → IN_PROGRESS)  ──────────────┘
```

Transition table (authoritative):

| # | From | To | Actor | Extra condition |
|---|---|---|---|---|
| T1 | OPEN | ASSIGNED | ADMIN | assignee provided, enabled, has ENGINEER or ADMIN role |
| T2 | ASSIGNED | OPEN | ADMIN | unassign |
| T3 | ASSIGNED | IN_PROGRESS | ENGINEER (assignee), ADMIN | — |
| T4 | IN_PROGRESS | RESOLVED | ENGINEER (assignee), ADMIN | resolution note non-empty |
| T5 | RESOLVED | IN_PROGRESS | EMPLOYEE (reporter), ADMIN | reporter only within 72h window; ADMIN any time |
| T6 | RESOLVED | CLOSED | ADMIN | — |
| T7 | CLOSED | OPEN | ADMIN | — |

- Invalid transition (any pair not listed) → HTTP 409 `INVALID_TRANSITION`.
- Attempt by wrong actor → HTTP 403.
- Concurrent updates use optimistic locking (`@Version`); conflict → HTTP 409 `CONFLICT`.

## 6. Non-Functional Requirements

- NFR-1 Security: server-side authorization on every endpoint; no secrets in code or logs; .env.example for configuration; structured error responses that never leak internals.
- NFR-2 Validation: all inputs validated; sensible length limits (title ≤ 200, description ≤ 5000, comment ≤ 2000).
- NFR-3 Performance: list endpoints respond < 500 ms locally with 10k incidents (indexed queries, pagination always on).
- NFR-4 Usability: responsive layout (desktop sidebar + mobile drawer), keyboard-accessible forms, visible focus states, WCAG 2.1 AA contrast for core text.
- NFR-5 Reliability: DB migrations via Flyway (never `ddl-auto` in any profile); application health endpoint for Docker healthchecks.
- NFR-6 Testability: business rules (workflow, SLA, permissions) live in services, unit-testable without HTTP; API tests cover authz boundaries.
- NFR-7 Data: only synthetic seed/demo data; no real personal data.

## 7. Out of Scope (v1)

- Email/SMS/push notifications
- File attachments on incidents
- SSO / OAuth2 social login / MFA
- Business-hours SLA calendars and holidays
- Multi-tenant organizations
- WebSocket real-time updates (polling is sufficient)
- Auto-close of stale RESOLVED incidents (documented as future improvement)
- Production cloud deployment

## 8. Open Questions Resolved

| Question | Resolution |
|---|---|
| Session cookies vs JWT? | JWT access + rotating refresh cookie — see ADR-002 |
| Ticket number format | `INC-<YYYYMMDD>-<4-digit sequence>` — human-readable, unique index enforces uniqueness |
| Who closes incidents? | ADMIN (T6); auto-close deferred to future work |
| Reopen window length | 72 hours, configuration constant |
| SLA deadline on reopen? | Clock pauses: deadline shifted by time spent resolved; original deadline preserved (FR-S7, decision C) |
