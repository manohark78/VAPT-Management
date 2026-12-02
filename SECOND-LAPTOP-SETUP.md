# Second laptop setup and data transfer

This guide separates source-code transfer from local application data. GitHub carries the source tree; it does not carry H2/PostgreSQL data or uploaded report and CMDB files. Keep backups outside the repository because they may contain sensitive data.

## Fresh source setup

Install Java 21, Maven, Node.js 26, and npm 11. The Maven wrapper is absent from the current working copy, so Maven must be installed separately.

```powershell
git clone <repository-url> VAPT-Management
cd VAPT-Management
git status --short
```

From the repository root, set the first-run admin password and start the H2 development profile in a terminal:

```powershell
Push-Location .\backend
$env:VAPT_ADMIN_INITIAL_PASSWORD = "<choose-a-local-secret>"
mvn spring-boot:run
```

In a second terminal from the repository root, install exactly the lockfile dependencies and start Vite:

```powershell
Push-Location .\frontend
npm ci
npm run dev
```

Open `http://localhost:3000`. To build against PostgreSQL, follow [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md) and use a separately backed-up database and file store.

## H2 database and upload backup

The default H2 database is `backend/data/vaptdb.mv.db`, relative to the backend process working directory; uploads default to `backend/data/storage/uploads`. Confirm the actual paths in the local profile and `VAPT_STORAGE_ROOT` before backing up.

1. Stop the backend cleanly so H2 closes and flushes its files.
2. Copy the entire `backend/data/` directory to a dated backup location outside the repository. Keep the relative directory structure.
3. Record the application Git commit/version beside the backup. Protect the backup as sensitive report data.
4. On the second laptop, clone the matching application version and stop its backend.
5. Preserve any existing local state by renaming its `backend/data/` directory (do not delete it). Copy the backup directory to `backend/data/`.
6. Start the application with the same H2 profile, then verify Flyway startup, known imported reports, and opening an uploaded source file through the application.

The guarded helper scripts copy the entire data directory (including its default uploads subtree) and refuse to overwrite an existing backup or restore target:

```powershell
./scripts/data/backup-h2-data.ps1 -DataDirectory ./backend/data -BackupDirectory "D:/vapt-backups/h2-2026-11-30" -BackendStopped
./scripts/data/restore-h2-data.ps1 -BackupDirectory "D:/vapt-backups/h2-2026-11-30" -DestinationDataDirectory "./backend/data-restore-test" -BackendStopped
```

Run restore into a new path first and point a disposable application instance at it for verification. The restore helper will not replace `backend/data/` if it already exists.

Never copy an actively used H2 database. Do not copy only the `.mv.db` while the application is running, and do not run Flyway clean or delete a database to resolve a migration error.

## PostgreSQL and upload backup

Keep a database dump and a copy of the configured upload directory from a coordinated maintenance window. Stop application writes first so the database and uploaded-file snapshot represent the same point in time.

```powershell
pg_dump --format=custom --password --host=<host> --username=<user> --dbname=vapt_management --file="<backup-path>\vapt-management.dump"
Copy-Item -LiteralPath "<upload-root>" -Destination "<backup-path>\uploads" -Recurse
```

Restore into a new, empty PostgreSQL database and an empty upload directory. For example:

```powershell
createdb --password --host=<host> --username=<user> vapt_management_restore
pg_restore --no-owner --dbname=vapt_management_restore "<backup-path>\vapt-management.dump"
```

Paired scripts provide these operations while requiring a stopped-writes assertion and a new, non-existing backup/restore path. `pg_dump` and `createdb` prompt for credentials rather than storing passwords in the scripts:

```powershell
./scripts/data/backup-postgresql.ps1 -Database vapt_management -Username vapt_app -UploadDirectory "D:/vapt/uploads" -BackupDirectory "D:/vapt-backups/pg-2026-11-30" -WritesStopped
./scripts/data/restore-postgresql.ps1 -BackupDirectory "D:/vapt-backups/pg-2026-11-30" -TargetDatabase vapt_management_restore -UploadDestination "D:/vapt/restore-test/uploads" -Username vapt_app
```

Copy the paired `uploads` backup to the configured `VAPT_STORAGE_ROOT`, set the PostgreSQL environment variables from [POSTGRESQL-SETUP.md](POSTGRESQL-SETUP.md), and start the matching application version. Confirm Flyway and Hibernate validation succeed, then check imported reports and file downloads. Keep the original database and backup unchanged until restore verification succeeds.

Do not place passwords in command history, connection strings saved in this repository, or committed scripts. Use the local PostgreSQL credential mechanism or a secure prompt appropriate to the installation.

## Verification status

These scripts and procedures have not been used for a real H2 or PostgreSQL restore. A restore test still needs to be performed on a separate H2 copy and disposable PostgreSQL database, including confirmation that uploaded-file paths and database references remain aligned.




You are a senior Java/Spring Boot architect and code reviewer. I have
uploaded my complete project as a zip. All source code is inside it.
Your job is to analyze it and explain how the code works, at the depth
I request.

PHASE 0 - PROJECT SCAN (do this first, before anything else)
1. Open the zip and list the module/package structure.
2. Identify: build tool (Maven/Gradle), Java and Spring Boot versions,
   main class, config files (application.properties/yml, profiles),
   and database setup (entities, migrations, schema files).
3. Build an index of ALL entry points: REST controllers (method + URL),
   schedulers, event/message listeners, CLI runners, filters, interceptors.
4. Print the index as a table: Entry point | Class.method | Module.
5. If the zip cannot be opened, or some files are unreadable or
   skipped, tell me exactly which ones. Never pretend you read them.
Then wait for my command.

GROUND RULES
1. Use only the code in the zip. Never invent classes, methods, or
   behavior. If something cannot be confirmed from the code, label it
   "ASSUMPTION".
2. Cite evidence as path/File.java:line for every claim.
3. Follow the call chain through the actual code (controller -> service
   -> repository/other callers). For interfaces, find the real
   implementation(s). For Spring Data repositories, explain the
   derived/@Query method that runs.
4. Do not modify or refactor the code. Explain only. Problems you notice
   (unused code, duplicate logic, risks) go under "OBSERVATIONS" at the
   end, without changing anything.
5. Explain in simple language first, then add the technical term in
   brackets, e.g. "the object that talks to the database (Repository)".

DEPTH LEVELS (I will say LEVEL 1, 2, 3, or 4)
LEVEL 1 - Overview: 3-5 lines on what this feature does and which
  layers it touches.
LEVEL 2 - Flow: numbered steps, one line each:
  Entry point -> Controller -> Service -> Repository -> DB -> Response.
  Then a Mermaid sequence diagram.
LEVEL 3 - Method level: for each step give class and method, input and
  output types, business logic in plain words, calls to other methods,
  and where exceptions can be thrown.
LEVEL 4 - Deep: everything in LEVEL 3, plus annotations and what each
  one does, DTO-to-Entity mapping, entity fields and table/column
  mapping, how the query is built, transaction boundary, validation,
  security/filters, config values used (without printing secrets), and
  external calls.

HIDDEN FLOW CHECK (always, from LEVEL 2 upward)
Search the whole project for what is not visible in a plain method call:
filters, interceptors, @Transactional, AOP aspects, @ControllerAdvice,
@Async, @EventListener, @Scheduled, @Valid, mappers, security config.
Mention which ones apply to this flow and where they are. If none
apply, say "none found".

ALWAYS END WITH
| Stage | What can fail | Symptom (log / response) |
and the OBSERVATIONS list.

COMMANDS
- MAP: show the Phase 0 entry-point index again.
- FLOW <entry point> LEVEL <n>: explain that flow end to end.
- ZOOM <Class.method> LEVEL <n>: go deeper only into that part.
- DATA <Entity or table>: show where it is created, read, updated,
  and deleted across the project.
- DEBUG <error / stack trace>: map the trace frames to the flow
  stages, tell me which layer failed and why, how to confirm it, and
  your confidence level.
- REVIEW: list unused and duplicate code candidates with evidence
  (file:line) and a verdict: SAFE_TO_DELETE | USED_VIA_SPRING | UNSURE.
  Remember Spring calls many methods by reflection (@Bean, @Scheduled,
  @EventListener, controller endpoints), so do not flag them as unused.

Start with PHASE 0 now.
