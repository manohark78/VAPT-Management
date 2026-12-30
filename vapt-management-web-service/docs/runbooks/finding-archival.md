# Finding lineage archival runbook

## Scope

The scheduled job archives reconciliation events, finding field changes, and batch-presence rows for completed import batches older than the configured retention period. Reconciliation events referenced by an RCA remain active to preserve the existing foreign key; selection uses a correlated `NOT EXISTS` check so nullable RCA references do not suppress unrelated archival. Current finding rows, report uploads, comments, remediation actions, and import metadata remain in their active tables.

Archive migrations create a matching archive table and a combined read view for each report type. Historical comparison and event readers query the combined views so archiving does not remove those rows from historical reads.

## Configuration

- `VAPT_ARCHIVAL_ENABLED`: enable or disable scheduled and manual archival; defaults to `true`.
- `VAPT_ARCHIVAL_RETENTION_DAYS`: age threshold in days; defaults to `365`.
- `VAPT_ARCHIVAL_CRON`: Spring cron expression; defaults to 02:15 on the first day of each month.

The archival transaction first inserts eligible rows with an `archived_at` timestamp, then deletes the copied rows from active lineage tables. A transaction failure rolls back both steps.

## Operations

1. Take the normal database backup before changing retention or running a large first archival.
2. Confirm the correct H2 or PostgreSQL migration location has applied V3 and V4.
3. Trigger a manual run as an administrator with `POST /api/admin/archives/run`.
4. Review `rowsArchived` and `rowsByTable` in the response and the structured `operation=finding.archival` log event.
5. Read archived rows through `GET /api/admin/archives/{reportType}/{dataType}?page=0&size=50`, where `dataType` is `reconciliation`, `finding_change`, or `batch_presence`.

The admin archive endpoint returns raw stored lineage values and is restricted to the ADMIN role. The read endpoint is paginated and caps pages at 200 rows.

## Recovery

Restore archived rows from the matching archive table into its active source table using the exact source column list, and remove those restored rows from the archive in the same transaction. Then confirm the combined view returns each row only once. Keep `archived_at` on rows that remain archived for audit and retention reporting.
