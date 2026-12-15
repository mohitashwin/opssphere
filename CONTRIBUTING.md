# Contributing to OpsSphere

This repository is a single-developer portfolio project. These conventions
keep it consistent and reviewable; they apply to any future contributor.

## Prerequisites

See the [README quick start](README.md#quick-start): Docker Desktop for the
container stack, JDK 21 + Node 24 + PostgreSQL 17 for local development.

## Development workflow

1. Create a branch from `master` for each piece of work.
2. Make the change with tests (see below).
3. Run the relevant checks locally — **never commit red**:
   - Backend: `cd backend && ./mvnw test` (Windows: `.\mvnw.cmd test`)
   - Frontend: `cd frontend && npm run lint && npm test`
   - Container changes: `docker compose up --build -d` and smoke-test
     `http://localhost:8088`
4. Commit in logical groups with a single-line summary in the imperative
   mood ("Add …", "Fix …", "Harden …") — see `git log` for the house style.

## Code conventions

### Backend (Java 21 / Spring Boot 4)

- Package layout: `config / security / auth / common / user / incident /
  sla / analytics / audit`; each feature module keeps
  `controller / service / repository / entity / dto`.
- Controllers parse HTTP and call one service — no business logic in
  controllers. Services own transactions and authorization decisions that
  need data. Entities never cross the HTTP boundary (DTOs in/out).
- Schema changes are **Flyway migrations only** (`V<n>__description.sql`).
  Never edit an applied migration; add a new one. `ddl-auto` stays `none`.
- New auditable actions publish a domain event consumed by `AuditListener`
  — do not write `audit_logs` directly.
- Workflow changes go through the typed transition rules; invalid
  transitions must fail with 409 `INVALID_TRANSITION`.

### Frontend (React 19 / TypeScript / Vite)

- `npm run lint` (oxlint) and `npm test` (vitest) must pass.
- API calls go through the typed `apiClient` in `src/services` — never
  `fetch` directly from components.
- The UI may hide actions a role cannot perform, but the backend is the
  only enforcement point; never rely on UI checks for security.

### Configuration and secrets

- New environment variables are added to `.env.example` **with a comment**,
  and read with a safe dev default where one exists.
- Real secrets never enter Git: `.env`, `deploy/prometheus/scrape_token`,
  and anything under `target/` are gitignored. Keep it that way.

## Testing expectations

| Change type | Minimum verification |
| --- | --- |
| Backend logic | unit/slice test in the matching `*Test` |
| API contract | MockMvc test incl. the authorization matrix row |
| Frontend component | vitest + Testing Library test |
| Compose/nginx | `docker compose config -q` + login smoke on `:8088` |
| Dependencies | OWASP dependency-check (see `docs/DEPLOYMENT.md` §10) |

## Reporting security issues

Please do not file security issues in public trackers. Contact the
repository owner privately with reproduction steps.
