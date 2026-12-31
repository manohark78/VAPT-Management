# VAPT Management web service

This Java 21 Spring Boot service runs the REST API, serves the compiled React UI and manages PostgreSQL data. It imports six report types, enriches findings from CMDB, reconciles complete snapshots and tracks comments, remediation, RCA and exports.

Run commands from this directory with JDK 21 and Maven installed. These steps also work when only the service directory is checked out.

## Local development

For a new database, supply `VAPT_ADMIN_INITIAL_PASSWORD` through your environment for the first start. The bootstrap account is defined in [BootstrapAdminRunner](src/main/java/com/company/vapt/user/service/BootstrapAdminRunner.java). Remove the initial password from the environment after provisioning.

```powershell
$env:SPRING_PROFILES_ACTIVE = 'dev'
mvn -Pdev spring-boot:run
```

Open [the application](http://127.0.0.1:8080). Maven's `-Pdev` includes the embedded database dependencies. Spring's `dev` profile starts PostgreSQL on port 5434 and reuses `./data/embedded-postgres-data`. Override these with `VAPT_EMBEDDED_POSTGRES_PORT` and `VAPT_EMBEDDED_POSTGRES_DATA_DIRECTORY`. Keep the same working directory or set an absolute path to reuse local data.

## External PostgreSQL

Use an existing PostgreSQL server and a dedicated application database. Give the database role permission to run Flyway migrations. Set `VAPT_DB_PASSWORD` through a protected environment variable or secret store. Change the following example to match the server.

```powershell
$env:VAPT_DB_URL = 'jdbc:postgresql://127.0.0.1:5434/vapt'
$env:VAPT_DB_USERNAME = 'vapt_app'
$env:SPRING_PROFILES_ACTIVE = 'postgresql'
mvn spring-boot:run
```

Use `postgresql` for external database testing. For production, set `SPRING_PROFILES_ACTIVE=prod` explicitly in the service environment, configure trusted HTTPS forwarding, and use the actual database host, port and TLS settings. Secure cookies require HTTPS. Set persistent paths for `VAPT_STORAGE_ROOT` and `VAPT_EXPORT_STORAGE_ROOT`. Keep credentials, uploads, reports and database directories out of source control.

```powershell
$env:SPRING_PROFILES_ACTIVE = 'prod'
mvn -DskipTests package
java -jar target/vapt-management-0.0.1-SNAPSHOT.jar
```

The JAR includes the UI under `src/main/resources/static/`. To refresh it, run the web app build first or copy its generated `index.html` and `assets/` into that location before packaging.

Flyway runs [PostgreSQL migrations](src/main/resources/db/migration/postgresql/) on startup. The current V1 baseline targets a fresh schema. Check migration history before reusing a legacy database from the former V1–V23 chain. Back up existing data before upgrades.

## Configuration files

Spring loads the base file and applies the selected profile. Set environment variables for each deployment. Maven build profiles and Spring runtime profiles have separate purposes.

| File | Purpose |
| --- | --- |
| [application.yml](src/main/resources/application.yml) | Shared settings including HTTP port 8080, uploads, exports, enrichment, monitoring and archival. Defaults to Spring profile `dev`. |
| [application-dev.yml](src/main/resources/application-dev.yml) | Binds to loopback, configures embedded PostgreSQL and adjusts batch sizes. |
| [application-postgresql.yml](src/main/resources/application-postgresql.yml) | External database credentials, HikariCP pool, JDBC settings, schema validation and Flyway. |
| [application-prod.yml](src/main/resources/application-prod.yml) | Imports the PostgreSQL configuration, enables forwarded headers and secure cookies, sets a 30-minute session timeout and disables dashboard caching. |
| [application-test.yml](src/test/resources/application-test.yml) | Local automated tests with isolated embedded PostgreSQL on an assigned port and storage under `target/`. |
| [application-integration-test.yml](src/test/resources/application-integration-test.yml) | External PostgreSQL compatibility tests. Imports the PostgreSQL configuration and declares test connection overrides. |

## PowerPoint maintenance

Start with [PowerPointExportService](src/main/java/com/company/vapt/finding/service/PowerPointExportService.java) for appearance and [ExecutiveSnapshotService](src/main/java/com/company/vapt/finding/service/ExecutiveSnapshotService.java) for data.

| Change | Method |
| --- | --- |
| Slide order and inclusion | `render()` |
| Executive totals and owner response | `lifecycle()`, `accountability()` |
| Asset and SLA breakdowns | `internalOverview()`, `asset()`, `breakdown()` |
| Remediation and owner tables | `summary()`, `details()` |
| Incomplete mappings | `gaps()` and the snapshot's `Row.gap()` |
| Fonts, colors, widths and alignment | `drawTable()`, `setCellText()`, `text()`, `drawKpiCard()` |
| Underlying fields, historical values and totals | Snapshot `scan()`, `row()`, `Counts.record()` |

Coordinates are in points on a 960 × 540 slide. A table's header and row arrays must have the same order. For example, moving CM6 before CM5 in `gaps()` requires swapping both the labels and the two getters. Check widths in `drawTable()`, which recognizes some tables by header text. Preserve the check that grouped counts match the total.

`VAPT_PPTX_TEMPLATE` optionally loads a theme deck. `openTemplate()` removes existing slides from the in-memory copy. The exporter creates the slide content in Java. Editing a downloaded deck affects only that copy.

## Verification

```powershell
mvn -Pdev -Dtest=ExecutiveSnapshotIntegrationTest test
mvn -Pdev test
```

After a slide change, export a fresh deck as Admin or Executive. Compare totals with the same snapshot date and check long names, missing mappings, empty reports and page breaks in PowerPoint.

External compatibility tests require `VAPT_PG_TEST=true`. Use a disposable test database. Set both `VAPT_PG_TEST_URL`, `VAPT_PG_TEST_USERNAME`, `VAPT_PG_TEST_PASSWORD` and the corresponding `VAPT_DB_*` variables to that same test database in an isolated shell. The imported settings also read the shared variables. Never run these tests with production credentials.

See the [multipart upload runbook](docs/runbooks/multipart-report-uploads.md), [archive runbook](docs/runbooks/finding-archival.md) and [performance guide](docs/performance-validation.md).
