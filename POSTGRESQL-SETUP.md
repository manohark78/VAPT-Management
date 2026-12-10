# PostgreSQL setup and migrations

The application keeps dialect-specific migrations in:

- H2: `backend/src/main/resources/db/migration/h2/`
- PostgreSQL: `backend/src/main/resources/db/migration/postgresql/`

Both sets currently contain V1–V4 for the redesigned schema. V1 creates the current report-specific schema. V2 adds normalized CMDB lookup storage and uses PostgreSQL's `gen_random_uuid()`. V3 adds composite indexes. V4 creates archive tables and combined read views. PostgreSQL keeps the H2 schema shape while using PostgreSQL-native SQL where behavior differs.

## Configure a PostgreSQL test database

Create a disposable, empty database and provide:

```powershell
$env:SPRING_PROFILES_ACTIVE = 'postgresql'
$env:VAPT_DB_URL = 'jdbc:postgresql://localhost:5432/vapt_test'
$env:VAPT_DB_USERNAME = 'vapt_test'
$env:VAPT_DB_PASSWORD = 'replace-with-test-password'
$env:VAPT_FLYWAY_TARGET = '4'
```

Then start the backend from `backend` with `mvn spring-boot:run`. Flyway creates the V1–V4 schema and Hibernate validates entity mappings. Keep PostgreSQL data outside this test database until the migration and compatibility checks pass.

To run the PostgreSQL integration test, set `VAPT_PG_TEST=true`, `VAPT_PG_TEST_URL`, `VAPT_PG_TEST_USERNAME`, and `VAPT_PG_TEST_PASSWORD`, then run:

```powershell
mvn -Dtest=PostgreSqlCompatibilityIntegrationTest test
```

The H2/PostgreSQL migration parity check is also covered by `ObservationMigrationSafetyTest`. The standalone checker is `backend/scripts/verify-postgresql-migrations.py`.

## Existing databases

The earlier V1–V23 schema used a different table layout. The current V1 is a new schema baseline, not a continuation of that history. Do not point it at a database carrying the old V1–V23 Flyway history, and do not run `flyway repair` to suppress checksum errors. Converting existing findings and audit data requires a separately designed, backed-up data migration. For development testing, use a fresh disposable database.
