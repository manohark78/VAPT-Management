# Reconciliation Progress Logging

## Implemented

Reconciliation commits a durable checkpoint after every source or missing-finding chunk. The orchestration service does not wrap the entire run in one transaction, so each worker chunk transaction can commit independently and a later failure can resume from the last completed chunk. It also emits an aggregate `event=progress` record every ten chunks so a large import has a clear progress marker without logging every 1,000-row batch twice.

Source progress includes the run-wide processed row count, accepted-row total, completion percentage, average rows per second, elapsed run time, and cumulative outcome counts. Missing-finding progress reports the cumulative resolved count and cursor after each ten chunks. Existing per-chunk persistence and checkpoint records remain available for diagnosing an individual batch.

The reconciliation worker reads `vapt.reconciliation.batch-size`. The dev profile sets it to `1000`; the worker caps configured values at 1,000. For an import with 185,000 accepted rows, this reduces source chunks from about 740 at 250 rows per chunk to about 185. Runtime improvement depends on database and workload and should be measured; chunk size alone does not guarantee a particular completion time.

## Log examples

```text
operation=finding.reconciliation event=started status=RUNNING ... checkpointPhase=SOURCE lastSourceRow=0
operation=finding.reconciliation event=checkpoint status=COMMITTED ... phase=SOURCE ... chunkRows=1000 ...
operation=finding.reconciliation event=progress status=RUNNING ... phase=SOURCE chunksCompleted=10 rowsProcessed=10000 totalRows=185000 percentComplete=5.4 rowsPerSecond=... durationMs=...
operation=finding.reconciliation event=progress status=RUNNING ... phase=MISSING chunksCompleted=10 findingsResolved=10000 durationMs=... lastFindingId=...
operation=finding.reconciliation event=completed status=SUCCESS ... recordsScanned=185000 ... durationMs=...
```

Progress records are written at INFO level. Source progress is emitted on every tenth chunk and on the final source chunk. Missing-phase progress is emitted every tenth chunk; the completion record reports final totals.

## Verify locally

1. Build the backend and run the focused reconciliation tests (or the full test suite if validating a release).
2. Start with the `dev` profile and confirm the worker's checkpoint logs show `chunkRows=1000` for source reconciliation. The H2 startup log's `chunkSize` field describes enrichment, not reconciliation.
3. During a sufficiently large import, filter logs for `operation=finding.reconciliation event=progress` and confirm that `rowsProcessed` increases and `percentComplete` approaches 100.
4. For a complete snapshot that resolves missing findings, confirm `phase=MISSING` progress appears when at least ten missing chunks are processed.

The current progress fields describe work completed by the reconciliation run. They do not estimate remaining time, because per-chunk cost can vary with identity matches, lifecycle changes, and database load.

Validation run: snapshot reconciliation integration checks passed 2/2, including missing-finding closure and chart totals. The 1,000-row performance integration suite passed 7/7 with `vapt.reconciliation.batch-size=1000`; logs showed `chunkRows=1000` across all six report types and aggregate source progress at 100% for each 1,000-row sample. Frontend tests passed 10/10, the frontend production build passed, and the backend package succeeded. A real large-file benchmark still needs to be measured on the dev database.

## Scope

Enrichment and staging already have their own timing and status logs. This change adds reconciliation progress only; it does not add a second progress stream to enrichment or staging.
