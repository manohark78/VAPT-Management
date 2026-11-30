# Application logging and execution timing

## Current implementation

The application uses its existing SLF4J/Logback and Micrometer dependencies. Logs are written to the console and to a size-and-time rolling file under `./logs` by default. The log directory, file name, retention days, and total archive size can be configured with `VAPT_LOG_DIR`, `VAPT_LOG_FILE_NAME`, `VAPT_LOG_MAX_HISTORY`, and `VAPT_LOG_TOTAL_SIZE_CAP`.

Log timestamps use UTC. Each request receives a validated `X-Correlation-ID` and `X-Trace-ID`; an invalid or overlong value is replaced, and both values are returned in response headers. If no trace ID is supplied, the accepted correlation ID is reused. Business exceptions are logged by diagnostic code without their potentially user-supplied messages. Generic failures retain stack frames through a sanitized exception that strips messages and causes. Import stage state, reconciliation run state and checkpoints remain the durable source of truth; application logs are diagnostic only.

The current pipeline emits bounded lifecycle summaries for file detection and parsing, distinct CMDB dataset/version lookup totals, enrichment chunks and totals, observation persistence and backfill chunks, reconciliation checkpoints/results, parity totals, and four-snapshot comparison scope/counts. Performance events include operation, stage, status, UTC start/completion instants, non-negative elapsed milliseconds and available trace/correlation/batch/run/report context. Failure logs use exception type and stack frames with message/cause removed where pipeline content could be sensitive.

## Privacy and operating guidance

- Do not add uploaded row data, finding text, comments, remediation text, credentials, tokens, SQL bind values, or raw request parameters to logs.
- Log batch/run identifiers, report section, stage, bounded counts, status and diagnostic codes.
- Emit summary and bounded chunk events; never emit one line per source row.
- Do not treat metrics or logs as durable workflow status. Import, enrichment and reconciliation entities/checkpoints remain authoritative.
- No hosted telemetry or external logging dependency is configured.

## Acceptance still required

Backend tests and runtime checks have not run in this environment because Maven is unavailable. Validate generated/preserved correlation IDs, upload success and failure summaries, sensitive-data redaction, dataset lookup counts/durations, observation chunk routing and retry/restart, reconciliation pause/resume/checkpoint logs, four-snapshot comparisons, and log rotation in the consolidated test cycle. No async processing executor was found in the inspected backend source; if an async executor is introduced, it must propagate and restore the MDC context and have a test for that behavior.

The disposable-H2 direction authorizes recreation of the old developer database. In this checkout, the relative URL resolves to `data/vaptdb.mv.db`, with uploaded files under `data/storage/uploads`; both remain untouched. Migration-only V1–V23 validation passed on a separate temporary empty plain-H2 database. Spring startup and entity validation still need Maven-enabled execution; preserve the uploads if replacing the developer DB.
