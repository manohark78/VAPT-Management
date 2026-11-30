# VAPT Management

A modular monolith for managing vulnerability assessment reports, CMDB datasets, enrichment, finding reconciliation, remediation workflows, and reporting.

## Technology

- Backend: Java 21, Spring Boot, Spring Security, JPA, Flyway, and H2 for local development.
- Frontend: React, TypeScript, and Vite.

## Local development

Prerequisites: Java 21, Maven, Node.js 26, and npm 11. The Maven wrapper files are not present in the current working copy, so install Maven and use `mvn`.

1. Set `VAPT_ADMIN_INITIAL_PASSWORD` in your shell before the first backend startup. The application does not contain a default administrator password.
2. **Migration safety:** H2 development defaults Flyway to V23 so Flyway creates the complete schema required by the current entities (including V22 `cmdb_lookup_index_progress`). V17 is schema-only and observation reads still default to `legacy`; schema creation does not run backfill or cutover. H2 contents are disposable test data, but preserve `data/storage/uploads` when recreating the database. The PostgreSQL profile has no implicit migration target and requires `VAPT_FLYWAY_TARGET` explicitly.
3. From `backend`, run `mvn spring-boot:run` against that disposable database. H2 remains the local development database by default.
4. From `frontend`, run `npm ci` and then `npm run dev`.
5. Open `http://localhost:3000`.

The Vite development server proxies API calls to the backend at `http://localhost:8080`. When the backend is started from its directory as above, local H2 data and uploaded files default to `backend/data/` and are intentionally excluded from source control.

For PostgreSQL setup, use [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md). For a new laptop setup and safe database/upload transfer, use [SECOND-LAPTOP-SETUP.md](SECOND-LAPTOP-SETUP.md). Six-table cutover and rollback rules are in [OBSERVATION-CUTOVER-ROLLBACK.md](OBSERVATION-CUTOVER-ROLLBACK.md).

## Verification

- Backend tests: `mvn test` from `backend`.
- Frontend production build: `npm run build` from `frontend`.

See [ARCHITECTURE.md](ARCHITECTURE.md), [PRD.md](PRD.md), [IMPLEMENTATION.md](IMPLEMENTATION.md), and [HANDOFF.md](HANDOFF.md) for design, requirements, implementation status, and manual UAT notes.

Before a GitHub release, follow [RELEASE-CHECKLIST.md](RELEASE-CHECKLIST.md) and run its clean-tree safety check from a release worktree.

## Sensitive data

Do not commit report uploads, CMDB source files, local databases, logs, credentials, or customer data. These are excluded by `.gitignore`.
