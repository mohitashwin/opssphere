# OpsSphere — Resume Points

Ready-to-adapt material for a resume/CV and interview pitch. Every claim
here maps to code, tests, or a verified run in this repository — nothing
invented. Keep whichever length fits your resume format; do not stack all
three bullets (they describe the same project).

## 1. Three ATS-optimized bullets (pick one)

**Option A — full-stack + reliability angle**

> Built OpsSphere, a full-stack IT incident-management platform (React 19,
> Spring Boot 4.2, PostgreSQL/Flyway, Docker/nginx) featuring a typed
> incident workflow, role-based access control, and SLA tracking with
> pause-on-reopen semantics — 166 backend + 72 frontend automated tests,
> CI pipeline, and Prometheus observability.

**Option B — backend engineering angle**

> Designed and implemented concurrency-safe backend mechanics in a
> Spring Boot incident-management system: atomic per-day ticket numbering
> (row-locked counters), idempotent POST with key-based claim/replay
> (documented crash-window limitation), optimistic-lock workflow
> transitions, and an advisory-lock guard that makes last-admin demotion
> impossible under concurrent requests — each proven by dedicated tests.

**Option C — debugging/ops angle**

> Containerized and hardened a full-stack app behind nginx, diagnosing a
> production-style 502 caused by nginx's one-time DNS resolution of
> `proxy_pass`; fixed it with Docker's embedded resolver + variable
> upstream (bounded 5 s staleness), reproduced the failure and verified
> the fix against a recreated backend, and documented the root cause in
> the deployment runbook.

## 2. Short description (≈ 30 words, for a resume project line)

> **OpsSphere** — IT incident-management system: React + Spring Boot +
> PostgreSQL, typed workflow, RBAC, SLA tracking, audit trail. Dockerized
> with nginx reverse proxy, Prometheus metrics, and 238 automated tests.

## 3. Detailed description (≈ 100 words, for a portfolio/cover letter)

> OpsSphere is an end-to-end incident-management system for a help-desk
> team: employees raise tickets, engineers work them through a validated
> state machine, and admins manage users, SLA policies, and an append-only
> audit trail. I built the full stack — React 19/Vite/TypeScript front end
> with route-level code splitting, Spring Boot 4.2/Java 21 back end with
> JPA/Hibernate and Flyway migrations on PostgreSQL, JWT auth with
> rotating refresh tokens, and a Docker Compose deployment with nginx,
> Prometheus, and health-checked services. Reliability work includes
> atomic ticket numbering, idempotent creates, last-admin concurrency
> protection, and SLA breach evidence written transactionally. Verified
> with 166 backend + 72 frontend tests, a 23-check browser smoke suite,
> and an OWASP dependency scan with documented findings.

## 4. Skills inventory (honest, project-verified)

**Languages:** TypeScript, Java 21, SQL, HTML/CSS.

**Frontend:** React 19, React Router, Vite, Tailwind CSS, Vitest +
Testing Library, route-based code splitting, accessible form/table
patterns.

**Backend:** Spring Boot 4.2 (Spring Security, Spring Data JPA, Bean
Validation, Actuator), Hibernate ORM, Flyway, Jackson, Micrometer/Prometheus.

**Data:** PostgreSQL (constraints, indexes, advisory locks, `ON CONFLICT`,
window/aggregate queries), migration design, 3NF with documented
denormalizations.

**DevOps & tooling:** Docker / Docker Compose, nginx (proxy, resolver
behavior, security headers), GitHub Actions CI, OWASP dependency-check,
OpenAPI/Swagger, Prometheus scraping.

**Practices:** test-driven verification (unit/slice/MockMvc + browser
smoke), ADRs, root-cause debugging (502 stale-DNS incident), RBAC threat
modeling, idempotency & concurrency design, documentation (architecture,
API, security review, deployment runbook).

## 5. Interview soundbites (one line each)

- *"The hardest bug was a 502 where every container was healthy — nginx
  had cached the backend's IP at startup; I reproduced it, fixed it with
  request-time DNS resolution, and proved it by recreating the backend."*
- *"Last-admin protection uses a Postgres advisory lock so concurrent
  demotions serialize instead of racing to zero admins."*
- *"Ticket numbers come from a row-locked per-day counter — the original
  count-based scheme could reuse numbers after deletions."*
- *"The refresh token lives in an HttpOnly SameSite=Strict cookie and is
  rotated on every use; presenting an old one revokes the whole family."*
- *"SLA deadlines are snapshots — reopening a ticket shifts the deadline
  by the time spent resolved, and late resolutions write breach evidence
  in the same transaction."*

## 6. Honesty notes (keep these when adapting)

- The project is a **portfolio/educational** system; it has no commercial
  users or production traffic. Do not claim otherwise.
- CI (`.github/workflows/ci.yml`) is written — do not claim "CI green"
  until the workflow has actually run on GitHub; quote the local
  equivalents instead (166/166, 72/72 + lint, 23/23 smoke, OWASP exit 0
  with 2 suppressed CVEs).
- The idempotency design is **not fully crash-consistent**: a crash after
  the business commit can lead to duplicate execution after stale-claim
  recovery. Never describe it as "exactly-once" or "crash-consistent".
- Screenshots in `docs/screenshots/` are real captures from the local
  container stack.
- Test/quality numbers above were re-verified in Phase 10 on this machine;
  rerun the commands in `README.md` → Testing before quoting them.

## 7. Implemented features vs. independently demonstrated proficiency

State these separately on a resume or in interviews — conflating them is
how candidates get caught out.

| Area | Implemented in the project | Independently demonstrated? |
|---|---|---|
| Backend concurrency (atomic counters, advisory lock, optimistic locking) | Yes, with dedicated race tests | **Yes** — written, run and re-verified locally (166/166, Phase 10) |
| Idempotency claim/replay | Yes, with documented crash-window limitation | **Yes** — behavior proven by tests; limitation stated honestly |
| JWT + rotating refresh cookies, RBAC | Yes | **Yes** — auth/visibility suites + live browser smoke |
| Docker/nginx stack incl. stale-DNS fix | Yes | **Yes** — bug reproduced and fix verified against a recreated backend |
| Prometheus + scrape token | Yes | **Yes, locally** — target scraped `up=1` on this machine; no long-running production metrics |
| GitHub Actions CI | Workflow authored in full | **Not yet** — never executed on GitHub; say "written, first run pending" until it has run |
| OWASP dependency scanning | Configured + suppressions documented | **Yes, locally** — exit 0 on this machine; NVD data freshness depends on last run |
| Production operations | No production deployment exists | **No** — do not imply production experience |

## 8. Describing AI-assisted development (accurate phrasing)

This project was built with **AI-assisted development tooling** (an
AI coding agent) under your direction. Describe it neither as
purely-handwritten nor as "the AI built it". Accurate framing:

> "I built OpsSphere using AI-assisted coding tools. I owned the
> requirements, architecture decisions and phase-by-phase approvals,
> reviewed the produced code and documentation, and personally ran and
> interpreted every verification suite — 166 backend tests, 72 frontend
> tests, browser smoke, OWASP scan — before accepting each change. The AI
> accelerated implementation; design authority, quality gates and the
> honesty of every claim in the docs stayed with me."

Interview rules of thumb:
- Volunteer the tooling before being asked — interviewers care about
  *judgment*, and hiding assistance looks worse than disclosing it.
- Pair every AI-assisted claim with something **you** verified: a test
  you ran, a bug you reproduced, a trade-off you chose.
- Never claim tools you did not use, and never claim a suite is green
  without having run it yourself.
