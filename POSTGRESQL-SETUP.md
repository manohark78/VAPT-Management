# PostgreSQL setup and migrations

## Test locally on Windows

Use Java 21 and Maven. Run these commands from the repository root in PowerShell. The launcher finds Maven on PATH or in the local Maven wrapper cache. The compiled UI is included in the backend.

```powershell
.\start-vapt.ps1 -ShowConfig
.\start-vapt.ps1
```

The first command previews the profile, addresses, paths and Maven command without starting the app. The second starts the application. An empty local installation prompts for an **application administrator password**. Sign in at [http://localhost:8080](http://localhost:8080) with `manohar.kaloni@transunion.com` and that password. If a previous launch stopped before creating the account, use `.\start-vapt.ps1 dev -FirstRun`. This never resets an existing account. Stop the app with Ctrl+C.

| Mode | Command | Database and web access |
| --- | --- | --- |
| Embedded development | `.\start-vapt.ps1 dev` | Starts PostgreSQL on localhost, database `postgres`, and serves the UI locally over HTTP. |
| Own PostgreSQL for testing | `.\start-vapt.ps1 postgresql -FirstRun` | Uses an existing database and serves the UI on this device over HTTP. Omit `-FirstRun` after creating the admin. |
| Enterprise HTTPS | `.\start-vapt.ps1 prod` | Uses external PostgreSQL and secure cookies. Open the HTTPS address configured on the reverse proxy. Add `-FirstRun` for a new database. |

The launcher selects an explicit argument first, then `SPRING_PROFILES_ACTIVE`, then the local JSON profile, then `dev`. Use one profile at a time. Without the launcher, Spring defaults to `dev` in `application.yml`. From `vapt-management-web-service`, supply `VAPT_ADMIN_INITIAL_PASSWORD` on first use and run `mvn -Pdev spring-boot:run`. If using IntelliJ, enable Maven profile `dev`, reload Maven, set the working directory to `vapt-management-web-service` and run the Spring Boot application. The Maven profile supplies the embedded libraries. Spring selects the database at runtime.

Embedded PostgreSQL runs only while the app is running. For a local database viewer use `jdbc:postgresql://localhost:5434/postgres`, user `postgres`. The embedded library initializes a local trust database. No separate database password is needed. Keep this for local development with synthetic data. Data persists under `vapt-management-web-service/data/embedded-postgres-data`. If another database already occupies 5434, select a free port before launch.

```powershell
$env:VAPT_EMBEDDED_POSTGRES_PORT = '55432'
$env:SERVER_PORT = '8081'
.\start-vapt.ps1 dev
```

The corresponding UI address is now [http://localhost:8081](http://localhost:8081). To use a separate local cluster, set `VAPT_EMBEDDED_POSTGRES_DATA_DIRECTORY` to a new empty directory. Never use a managed server's data directory.

## Switch devices or databases

Clone the committed application on the other machine. Git does not transfer the database, uploads, exports, passwords or local JSON file. For independent testing, create a fresh database such as `vapt_test` and give the application role permission to create and update the schema. Flyway creates the tables on startup. Check the legacy schema warning below before using any existing database.

Run `.\start-vapt.ps1 postgresql -FirstRun` to enter the JDBC URL, username, database password and initial application password. To keep the URL and username on this machine, copy the example once and edit the copy.

```powershell
Copy-Item .\vapt.example.json .\vapt.local.json
```

```json
{
  "profile": "postgresql",
  "databaseUrl": "jdbc:postgresql://db-host:5434/vapt_test",
  "databaseUsername": "vapt_test"
}
```

Then use `.\start-vapt.ps1 -ShowConfig` to verify the destination and `.\start-vapt.ps1` to start. Add `-FirstRun` for the first login setup on a new database. The launcher reads the JSON connection details only for `postgresql`. Password prompts are masked. Keep credentials out of the JSON and the JDBC URL.

## Managed deployments

Use a normal Maven build without `-Pdev` and explicitly set `SPRING_PROFILES_ACTIVE=prod` for HTTPS deployments. Supply the following through the deployment environment. These values also take precedence over local connection settings in the launcher.

| Variable | Purpose |
| --- | --- |
| `VAPT_DB_URL` | JDBC URL such as `jdbc:postgresql://db-host:5434/vapt` with any required enterprise connection parameters. |
| `VAPT_DB_USERNAME` and `VAPT_DB_PASSWORD` | PostgreSQL role and password. |
| `VAPT_ADMIN_INITIAL_PASSWORD` | Initial app password for a fresh database. Remove after provisioning. |
| `VAPT_STORAGE_ROOT` and `VAPT_EXPORT_STORAGE_ROOT` | Persistent directories for uploads and exports. Keep separate locations for each environment. |

The default web port is 8080. The production profile enables forwarded headers and secure session cookies. Use the published HTTPS URL. To build a deployable JAR from `vapt-management-web-service`, run `mvn -DskipTests package`. For the development test suite, run `mvn -Pdev test` with its isolated embedded databases.

The embedded WAL limit can be overridden with `VAPT_EMBEDDED_POSTGRES_MAX_WAL_SIZE`. For managed PostgreSQL, configure WAL settings through the database service. The [performance guide](vapt-management-web-service/docs/performance-validation.md#server-sizing-and-checkpoint-checks) covers thread sizing and checkpoint measurement.

## Existing databases

Flyway applies V1–V29 from `vapt-management-web-service/src/main/resources/db/migration/postgresql/`. Hibernate then validates the mappings. The earlier V1–V23 schema used a different table layout. The current V1 is a new schema baseline, not a continuation of that history. Do not point it at a database carrying the old V1–V23 Flyway history, and do not run `flyway repair` to suppress checksum errors. Converting existing findings and audit data requires a separately designed, backed-up data migration. For development testing, use a fresh disposable database.
