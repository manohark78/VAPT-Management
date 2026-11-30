# Observation storage cutover and rollback

This procedure applies only to a disposable database or a verified clone. Never use it against the valuable developer H2 database. The normal development default is `VAPT_OBSERVATION_STORAGE_MODE=legacy`; startup and deployment do not switch table routing automatically.

## Routing modes

| Mode | Reads | Writes | Use |
| --- | --- | --- | --- |
| `legacy` | `finding_observation` | Legacy table only | Default, or before the new schema exists. |
| `dual` | Legacy table | Legacy and section table in the same transaction | Prepare parity and preserve legacy behavior. |
| `section` | Section-specific table | Section-specific and legacy table in the same transaction | Explicit cutover after parity; dual writes keep rollback parity current. |

The section table name comes only from `ObservationTableRegistry`. Backfill always targets the section table, regardless of the read mode. Do not remove the old table or disable mirrored writes in this release.

## Disposable rehearsal

1. Stop writes and make a restorable copy of the database and upload store. Restore the copy under a new database/file path; do not point the procedure at the original.
2. Start that copy with Flyway through V23 and `VAPT_OBSERVATION_STORAGE_MODE=dual`. For H2, explicitly override `SPRING_DATASOURCE_URL` to the copied H2 file. For PostgreSQL, use a dedicated disposable database and its `VAPT_DB_*` credentials.
3. Keep report imports paused during the final parity pass. Run the migration-only application with the `observation-backfill` profile and `VAPT_OBSERVATION_BACKFILL_ENABLED=true`. The runner copies every section in bounded restartable chunks, then scans all fields and missing/extra rows. It fails if any section does not report `VERIFIED` parity.
4. Inspect `observation_backfill_progress` for all six sections: `copy_status=COMPLETE`, `verification_status=VERIFIED`, equal row counts, and zero missing/mismatched/extra rows.
5. With writes still paused, rerun parity. Resume the application in `dual` mode, exercise import/read/export flows and compare them with the legacy result. New writes are mirrored atomically.
6. Only after the preceding project gates and explicit acceptance pass, set `VAPT_OBSERVATION_STORAGE_MODE=section` on the disposable environment and verify reads. This is an operator-controlled setting change, not an automatic migration action.

## Rollback

If section-mode reads fail, stop writes, set `VAPT_OBSERVATION_STORAGE_MODE=dual`, and restart. Reads return to the legacy table while both tables continue receiving writes. Keep the new tables and progress records for diagnosis. Rerun parity before any later cutover. Never use Flyway clean, drop a table, or copy a database file while H2 is running.

This source code and runbook do not constitute a successful rehearsal. The developer H2 remains at its known baseline and must not be used for these steps.
