# PostgreSQL profile setup

The application keeps H2 as the default local development database. PostgreSQL is selected explicitly with the `postgresql` or `prod` Spring profile.

## Environment variables

Set these variables in the shell or your IDE run configuration. Do not commit credentials:

- `VAPT_DB_URL` — for example `jdbc:postgresql://localhost:5432/vapt_management`
- `VAPT_DB_USERNAME` — database user
- `VAPT_DB_PASSWORD` — database password

Run the backend with the PostgreSQL profile:

```bash
# Windows PowerShell
$env:VAPT_DB_URL="jdbc:postgresql://localhost:5432/vapt_management"
$env:VAPT_DB_USERNAME="vapt_app"
$env:VAPT_DB_PASSWORD="<set-a-local-secret>"
$env:SPRING_PROFILES_ACTIVE="postgresql"

# From backend/
mvn spring-boot:run
```

For production, activate `prod`. `application-prod.yml` imports the same required PostgreSQL datasource configuration. It has no H2 fallback. If the URL, username, or password is missing, startup fails rather than silently creating or selecting an H2 database.

H2 development defaults Flyway to V23 to match the current entity schema. The PostgreSQL profile requires an explicit `VAPT_FLYWAY_TARGET`; it has no implicit migration target. On a disposable empty PostgreSQL test database, set `VAPT_FLYWAY_TARGET=23` to test the current schema, then unset it after the test. V17 creates the six observation tables without copying data, and the default observation route remains `legacy`; migrations do not perform backfill or cutover.

## Migration strategy

- Existing H2 migrations under `src/main/resources/db/migration/` remain unchanged. This protects checksums in existing local databases.
- PostgreSQL uses the parallel `src/main/resources/db/migration-postgresql/` history. It contains the same versioned migrations with PostgreSQL's `TEXT` type in place of H2's `CLOB` type.
- When adding a migration, add the corresponding PostgreSQL version in both locations. Keep all other SQL equivalent unless a genuine database-specific difference is required.
- Run `python scripts/verify-postgresql-migrations.py` from `backend/` to detect drift in the current migration copies.
- Never edit a migration that has already been applied. Add a new forward migration instead.

## Validation before production

1. Start with a disposable, empty PostgreSQL database and run the application using `postgresql`.
2. Confirm Flyway applies the complete migration history and Hibernate `ddl-auto=validate` succeeds.
3. Run the PostgreSQL integration suite on UAT/server with `VAPT_PG_TEST=true`:
   ```powershell
   $env:VAPT_PG_TEST="true"
   $env:VAPT_PG_TEST_URL="jdbc:postgresql://localhost:5432/vapt_test"
   $env:VAPT_PG_TEST_USERNAME="vapt_app"
   $env:VAPT_PG_TEST_PASSWORD="<set-a-local-secret>"
   mvn test -Dtest=PostgreSqlCompatibilityIntegrationTest
   ```
4. Test an existing H2 database separately to verify its Flyway checksums and demo data remain intact.
5. Back up both PostgreSQL and the uploaded source-file directory; test restoring them together.

H2's PostgreSQL compatibility mode is not a substitute for these tests. This repository checkpoint contains the PostgreSQL profile and migration path, but a real PostgreSQL migration run is still required before calling the profile production-verified.
