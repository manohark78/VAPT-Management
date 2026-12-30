# Phase 8 API baseline probe

`run-api-baseline.ps1` measures repeatable client-side GET latency for one or more already-running report API URLs. It performs configurable warmups, records each status/latency/response-body size, and reports mean and p50/p95/p99 latency per URL. Query strings are omitted from saved results. Response bodies and bearer tokens are never written to disk.

Run this against a local or test environment with synthetic or approved dummy data. Do not use production data for the first baseline.

```powershell
$env:VAPT_PERF_BEARER_TOKEN = "<short-lived test token>"
./vapt-management-web-service/scripts/performance/run-api-baseline.ps1 `
  -Uri "http://localhost:8080/api/reports/sections/WIZ/data?page=0&size=25&sort=observedAt&direction=desc" `
  -Iterations 200 -WarmupIterations 20 -JvmProcessId <java-pid>
```

Use a separate run per report type and API operation. Keep dataset size, report section, filters, sort, page, machine, JVM, database, and concurrency constant when comparing results. Output goes to `vapt-management-web-service/scripts/performance/results` by default; generated result files are local artifacts and should not be committed unless they contain only safe dummy-data measurements.

The probe intentionally does not seed findings or mutate application data. It measures API response latency and response-body bytes read by the client; byte counts reflect the HTTP client's negotiated content encoding. It does not measure import throughput, browser rendering, PostgreSQL query plans, database/index size, disk growth, or controlled concurrent load. Those require the Phase 6/7 schema and migration gates, a prepared synthetic dataset, and a real PostgreSQL test environment. Never interpret a run as a capacity or SLA guarantee.

## Synthetic report fixture

Generate an isolated deterministic CSV fixture without using organizational data:

```powershell
./vapt-management-web-service/scripts/performance/generate-synthetic-report.ps1 -RowCount 400000 -OutputPath ./vapt-management-web-service/scripts/performance/results/synthetic-400k.csv
./vapt-management-web-service/scripts/performance/generate-synthetic-cmdb.ps1 -HostCount 100 -Layout GCP -OutputDirectory ./vapt-management-web-service/scripts/performance/results/cmdb-gcp
```

The report fixture uses synthetic identities and `.invalid` targets. The CMDB fixture emits JAS, Network, GCP, Headcount and application-inventory files; choose `GCP`, `NETWORK`, or `INTERNAL` to match the report workflow you will exercise. The internal layout partitions target hosts across the three inventory datasets to avoid manufacturing ambiguous hits. Scripts refuse to overwrite existing output. They do not upload files or claim that 400K processing has been measured. Keep generated files under ignored `results/` and record report section, fixture layout, hardware, database and API parameters with benchmark results.

For a read-only PostgreSQL table/index footprint and a representative Data-page plan, use `postgresql-footprint.sql` after the six-table schema has been migrated. Its `EXPLAIN` query does not execute the page query; `EXPLAIN ANALYZE` is deliberately left commented because it runs the query against the database.
