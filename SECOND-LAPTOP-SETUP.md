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
