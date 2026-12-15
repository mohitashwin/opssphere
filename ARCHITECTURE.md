# OpsSphere — Architecture

The canonical architecture document lives at
**[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)** and covers:

- layered modular-monolith style and package structure (backend + frontend)
- authentication flow (JWT access + rotating refresh cookie) with sequence diagram
- technology version matrix and the Spring Boot 4 / Security 7 specifics
- architecture decision records ADR-001 … ADR-007
- error-handling contract and frontend–backend interaction

Related documents:

- [docs/DATABASE_DESIGN.md](docs/DATABASE_DESIGN.md) — ER diagram and schema decisions
- [docs/SECURITY_REVIEW.md](docs/SECURITY_REVIEW.md) — Phase 7 security review
- [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) — containers, CI, production posture
