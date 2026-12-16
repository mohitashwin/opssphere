# OpsSphere Deployment Guide (Phase 8)

Containerized local/dev stack, production posture, monitoring, CI, and
operational runbooks. Architecture decisions live in
[`ARCHITECTURE.md`](ARCHITECTURE.md); security review in
[`SECURITY_REVIEW.md`](SECURITY_REVIEW.md).

## 1. Prerequisites

| Tool | Version used | Notes |
| --- | --- | --- |
| Docker Desktop | 4.102.x (Engine 29.10.1, Compose v5.8) | WSL 2 backend |
| Node.js | 24.x | only needed for local dev / smoke / CI scripts |
| Java (JDK 21) | Temurin 21 | only for running Maven outside Docker |
| curl / PowerShell | any | verification commands |

Everything else (Maven, PostgreSQL, nginx, Prometheus) runs inside
containers — you do **not** install them on the host.

## 2. Configuration (environment variables)

The compose files read a root `.env` file (gitignored). Start from the
template:

```powershell
Copy-Item .env.example .env      # then edit values
```

| Variable | Default (dev) | Purpose |
| --- | --- | --- |
| `OPSSPHERE_DB_USERNAME` / `OPSSPHERE_DB_PASSWORD` | `opssphere_app` / dev password | PostgreSQL credentials (also used by the `db` service) |
| `OPSSPHERE_JWT_SECRET` | dev-only fallback | HS256 signing key; **production refuses to start without it** |
| `OPSSPHERE_ENV` | `development` | `production` is forced by the prod overlay |
| `OPSSPHERE_DEMO_DATA_ENABLED` | `false` | opt-in synthetic dataset (24 incidents, 3 demo users) |
| `OPSSPHERE_COOKIE_SECURE` | `false` | `true` in prod overlay (HTTPS-only cookies) |
| `OPSSPHERE_API_DOCS_ENABLED` | `true` | Swagger UI; `false` in prod overlay |
| `OPSSPHERE_CORS_ORIGINS` | `http://localhost:5173,http://localhost:8088` | allowed browser origins (the backend **rejects POSTs** with any other `Origin`) |

Rules:

* Real secrets never enter Git: `.env`, `deploy/prometheus/scrape_token`
  are gitignored; only `*.example` templates are committed.
* Containers always reach the database at the internal URL
  `jdbc:postgresql://db:5432/opssphere` — the host `.env` value of
  `OPSSPHERE_DB_URL` is intentionally **not** forwarded into containers.
* Never pass secrets on the command line in shared shells; prefer `.env`.

## 3. One-command startup (dev)

```powershell
docker compose up --build -d          # API + UI + database
```

With the synthetic demo dataset:

```powershell
$env:OPSSPHERE_DEMO_DATA_ENABLED = "true"
docker compose up --build -d
```

| URL | What |
| --- | --- |
| http://localhost:8088 | Web UI (nginx, proxies `/api/` to the backend) |
| http://localhost:8088/login | Login page |

Demo users (synthetic fixtures, documented on purpose):
`admin@opssphere.local`, `engineer1@opssphere.local`,
`employee1@opssphere.local` / `DevPass!2026`.

Only the frontend publishes a host port (`8088`). The database and the
backend are reachable **only** on the compose network; actuator endpoints
are not proxied by nginx (container healthchecks talk to the backend
internally).

## 4. Day-2 operations

```powershell
docker compose ps                       # status + health
docker compose logs -f backend          # API logs
docker compose logs -f frontend         # nginx access/error logs
docker compose restart backend          # rolling restart (data preserved)
docker compose down                     # STOP containers, keep the DB volume
docker compose down -v                  # STOP and DELETE the volume (see §7)
```

Data lives in the named volume `pgdata`. `down` (without `-v`) never
deletes it; the next `up` resumes with all incidents, audit entries, and
ticket counters intact (verified in Phase 8 §10).

## 5. Backup and restore

```powershell
# Backup (containerized pg_dump — no host psql needed)
docker compose exec -T db pg_dump -U $env:OPSSPHERE_DB_USERNAME -d opssphere --no-owner > backup.sql

# Restore into a running stack
Get-Content backup.sql -Raw | docker compose exec -T db psql -U $env:OPSSPHERE_DB_USERNAME -d opssphere
```

Take backups before upgrades that add migrations.

## 6. Monitoring overlay (Prometheus)

```powershell
# one-time: create the scrape token (never committed)
[guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N') |
    Set-Content deploy\prometheus\scrape_token -NoNewline

docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d
```

* Prometheus UI: http://localhost:9090/targets — target
  `opssphere-backend` must show **up**.
* The backend reads the token from the mounted docker secret
  (`/run/secrets/scrape_token`) and accepts it only for
  `GET /actuator/prometheus` (constant-time compare). Without the token
  that endpoint answers `401`; a normal ADMIN JWT also still works.
* Grafana is intentionally not included (adds credential surface with
  little value for this project). Point any external Grafana at
  `http://localhost:9090`.

## 7. Production posture

```powershell
$env:OPSSPHERE_JWT_SECRET   = '<openssl rand -base64 32>'
$env:OPSSPHERE_DB_PASSWORD  = '<strong password>'
docker compose -f docker-compose.yml -f docker-compose.prod.yml up --build -d
```

The prod overlay (`docker-compose.prod.yml`):

* **refuses to start** (`:?`) when `OPSSPHERE_JWT_SECRET` or
  `OPSSPHERE_DB_PASSWORD` is missing;
* forces `OPSSPHERE_ENV=production`, `OPSSPHERE_DEMO_DATA_ENABLED=false`,
  `OPSSPHERE_COOKIE_SECURE=true`, `OPSSPHERE_API_DOCS_ENABLED=false`;
* demo users are additionally blocked by
  `opssphere.security.demo-users.disable-in-prod=true`.

In front of the stack, run your own TLS-terminating reverse proxy
(Caddy, nginx, a cloud load balancer) that:

1. forwards HTTPS to `http://localhost:8088`,
2. sets `X-Forwarded-Proto: https` (the backend honors it via
   `server.forward-headers-strategy` when `OPSSPHERE_TRUST_PROXY=true`),
3. keeps `OPSSPHERE_CORS_ORIGINS` limited to the real UI origin(s).

Do **not** publish the `db` port. Treat `docker compose down -v` as a
destructive operation that is never part of routine restarts.

## 8. Browser smoke test

The Playwright-free CDP smoke suite drives headless Edge:

```powershell
# dev stack (vite :5173 + local backend :8080)
node frontend/scripts/browser-smoke.mjs

# containerized stack
$env:SMOKE_BASE = 'http://localhost:8088'
node frontend/scripts/browser-smoke.mjs
```

It creates incidents (e.g. `INC-YYYYMMDD-00xx`) and writes screenshots to
`docs/screenshots/`. To clean up a smoke incident manually:

```sql
-- run inside the container DB:
DELETE FROM incident_history WHERE incident_id = (SELECT id FROM incidents WHERE ticket_number = 'INC-YYYYMMDD-00xx');
DELETE FROM sla_breaches      WHERE incident_id = (SELECT id FROM incidents WHERE ticket_number = 'INC-YYYYMMDD-00xx');
DELETE FROM idempotency_keys  WHERE idempotency_key LIKE 'phase8-%' OR idempotency_key LIKE 'smoke-%';
DELETE FROM incidents         WHERE ticket_number = 'INC-YYYYMMDD-00xx';
```

There is deliberately **no** auto-delete API: incidents are append-only
business records (audit trail).

## 9. CI/CD (GitHub Actions)

`.github/workflows/ci.yml` runs on every push/PR with
`permissions: contents: read` and **never publishes** anything:

1. **backend** — Temurin 21 + `postgres:17` service; `./mvnw verify`
   (Flyway migrates a throwaway CI database; reports uploaded on failure);
2. **frontend** — Node 24; `npm ci`, lint, vitest, build;
3. **container** — validates all compose files, builds both images, boots
   the stack with health-gated `--wait`, curls the UI + login API, tears
   down with `-v`;
4. **dependency-check** — OWASP dependency-check (cached NVD data,
   optional `NVD_API_KEY` repo secret), fails on CVSS ≥ 10 outside the
   documented suppressions.

Verified on GitHub: run
[49831470853](https://github.com/mohitashwin/opssphere/actions/runs/49831470853)
(2026-12-16) passed **all four jobs** — backend 1m47s, frontend 39s,
container 1m32s, dependency-check 5m39s. The dependency-check job
consumed the `NVD_API_KEY` secret (masked in logs) to download the
448,115-record NVD dataset and cached it (122 MB) for later runs;
the CVSS ≥ 10 gate and the documented suppressions were unchanged.

## 10. Dependency security (OWASP)

```powershell
cd backend
$env:JAVA_HOME = [Environment]::GetEnvironmentVariable('JAVA_HOME','Machine')
.\mvnw.cmd org.owasp:dependency-check-maven:12.1.8:check `
    -DfailBuildOnCVSS=10 -Dformats=JSON,HTML `
    -DsuppressionFile=dependency-check-suppressions.xml
# report: backend/target/dependency-check-report.{json,html}
```

Known, documented finding (see the suppression file header): DOMPurify
3.4.17 bundled inside `org.webjars:swagger-ui` — admin-only, disabled in
production, no upstream fix yet as of 2026-12-15; the suppression carries
an explicit removal condition.

## 11. Troubleshooting

| Symptom | Likely cause | Fix |
| --- | --- | --- |
| `backend` unhealthy at first boot | Flyway + seed taking longer than the healthcheck start period | wait — `start_period=90s`; check `docker compose logs backend` |
| UI loads, login returns **403 "Invalid CORS request"** | browser `Origin` missing from `OPSSPHERE_CORS_ORIGINS` | add the origin to `.env`, `docker compose up -d` (recreates backend) |
| `frontend` unhealthy but UI works | healthcheck hit `::1` while nginx listens IPv4 | fixed in the Dockerfile (`127.0.0.1`); rebuild |
| Login/API returns **502** after a `backend` recreation while all containers are up | nginx cached the backend's old container IP (root cause: a literal `proxy_pass http://backend:8080` is resolved once at nginx startup) | fixed in `frontend/nginx.conf` (`resolver 127.0.0.11 valid=5s` + variable `proxy_pass` re-resolves per request); rebuild the frontend. Up to `valid` (5 s) of stale-IP 502s can remain right after an IP change — clients should retry |
| `port is already allocated` | leftover stack or another process on 8088 | `docker compose down`, then check `Get-NetTCPConnection -LocalPort 8088` |
| Migration failure on boot | volume has an older schema than the code | restore a backup (§5); do **not** delete the volume as a routine step |
| Prometheus target down | token file missing/rotated | recreate `deploy/prometheus/scrape_token` and restart the monitoring overlay |
| OWASP scan slow on first run | NVD bootstrap (~447k records) | set `NVD_API_KEY`, rely on the data cache afterwards |

## 12. Known limitations

* **Idempotency residual window (not fully crash-consistent):** a crash
  *between* the business commit and the idempotency replay-persistence
  write leaves a `PROCESSING` row; retries answer `409` until the
  processing timeout (`OPSSPHERE_IDEMPOTENCY_PROCESSING_TIMEOUT_SECONDS`,
  default 300 s) reclaims the claim — **and because the reclaim
  re-executes the request, a retry after recovery can create a duplicate
  incident if the original business TX had committed.** Full atomicity
  would require writing the replay row inside the business transaction
  (outbox pattern).
* **Refresh-token revocation** is per-token (rotation + reuse detection),
  not a global "log out all devices" list.
* **Grafana** is not part of the stack (see §6).
