# PostgreSQL setup and migrations

The application has one PostgreSQL migration chain at `backend/src/main/resources/db/migration/postgresql/`. V1–V10 create the current schema, normalized CMDB lookups, performance indexes, archive tables and views, effective dates, upload locks, bulk remediation indexes, and owner-email scope indexes. H2 and its migration scripts, driver, and console have been removed.

The `dev` profile starts embedded PostgreSQL 18.7 on port 5432. Its data persists under `backend/data/embedded-postgres-data`; the database is not cleared when the application stops. Automated tests use a separate embedded database directory under `backend/target/`.

## Configure a PostgreSQL test database

For a production-like run against an external PostgreSQL database, provide:

```powershell
$env:SPRING_PROFILES_ACTIVE = 'postgresql'
$env:VAPT_DB_URL = 'jdbc:postgresql://localhost:5432/vapt_test'
$env:VAPT_DB_USERNAME = 'vapt_test'
$env:VAPT_DB_PASSWORD = 'replace-with-test-password'
$env:VAPT_FLYWAY_TARGET = 'latest'
```

Then start the backend from `backend` with the `postgresql` or `prod` profile. Flyway applies pending PostgreSQL migrations and Hibernate validates entity mappings. Use a backed-up database when upgrading existing data. V1 is a fresh-schema baseline and does not convert the former V1–V23 database layout.

The normal test suite starts embedded PostgreSQL and does not need external database variables:

```powershell
mvn test
```

`ObservationMigrationSafetyTest` checks that the PostgreSQL migration chain is complete and that no H2 migration directory remains.

## Existing databases

The earlier V1–V23 schema used a different table layout. The current V1 is a new schema baseline, not a continuation of that history. Do not point it at a database carrying the old V1–V23 Flyway history, and do not run `flyway repair` to suppress checksum errors. Converting existing findings and audit data requires a separately designed, backed-up data migration. For development testing, use a fresh disposable database.
