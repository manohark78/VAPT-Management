# Flyway duplicate migration version fix

## Problem
Flyway's default `classpath:db/migration` location recursively discovered both the H2/common migrations and the PostgreSQL-specific migrations under `db/migration/postgresql`. Each set contains versions V1 through V15, so Flyway reported duplicate version 1 (and would report the other duplicate versions as well).

## Change
- Moved PostgreSQL-specific migrations from `backend/src/main/resources/db/migration/postgresql/` to the sibling directory `backend/src/main/resources/db/migration-postgresql/`.
- Updated `application-postgresql.yml` to use `classpath:db/migration-postgresql`.
- Left the default `classpath:db/migration` location unchanged for H2 development.
- Did not edit any SQL migration contents or version numbers.

## Expected behavior
- Default `dev` profile: Flyway scans only `classpath:db/migration` (15 versions).
- `postgresql` profile: Flyway scans only `classpath:db/migration-postgresql` (15 versions).
- `prod` imports the PostgreSQL configuration and therefore uses the PostgreSQL migration location.

## Validation
A static check confirms each configured directory contains V1–V15 exactly once and has no duplicate versions. This does not replace running the application against H2 or a real PostgreSQL instance.
