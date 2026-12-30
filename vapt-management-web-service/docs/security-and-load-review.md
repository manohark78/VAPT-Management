# VAPT reliability and security control checks

Local run on 29 December 2026 against commit e0d3f0b. The application source was unchanged. The tests used disposable embedded PostgreSQL and synthetic identities. No enterprise systems or user files were involved.

## Security and integrity coverage

All 138 selected backend tests in 20 classes and 12 frontend tests passed. These results cover existing automated controls. They do not certify the deployed application or identify every vulnerability.

| Area | Cases exercised |
| --- | --- |
| Identity | Wrong password handling, lockout, successful login, one-time account activation, CSRF bootstrap |
| Authorization | Unauthenticated requests, user access restrictions on administration and imports, per-owner filtering, explicit scope changes, rechecking ownership and mail after reassignment |
| Approvals | CM5 workflow, CM6 cannot decide, self-approval blocked, ambiguous reviewers, prior target dates and comment pairing |
| Files | Empty or invalid inputs, upload limits, invalid filename and file type rejection, cleanup after failure, storage separation and retention |
| Integrity | Competing imports, rollback and replay, duplicate handling, interrupted publication, bulk preview consistency, mapping updates during edits, scoped exports |

Production configuration uses secure, HttpOnly, SameSite=Lax session cookies and a 30-minute session timeout. The default application profile is dev. Confirm the effective production profile and HTTPS configuration before deployment. The prod profile fail-fast test passed with database configuration absent. No deployment, proxy, mail server or SSO integration was tested. No current vulnerability advisory database was available offline. The dependency check was limited to local package inventory and did not establish CVE status.

## Workload

A session issues one request at a time, then pauses. Sessions start over two seconds. Half of requests check the session, a third fetch 25 Data rows and the rest read dashboard summaries. Authenticated users had separate sessions with the same broad application grant against 150,123 Internal VA findings. Login was sequential and excluded from the measured windows. These are API times, not page rendering times. A 100-user window does not mean 100 simultaneous requests.

- A used test defaults, 10 maximum pool connections and dashboard caching. Both initial and follow-up imports overlapped 50 users. The initial dashboard began empty. Other tests shared the machine during imports. Post-publication windows followed the second report.
- B and C used the prod pool settings (20 maximum, 5 idle) and disabled the dashboard cache in isolated test copies. Both ran after a single report. They used the test profile, not an enterprise deployment. Differences from A include report history and machine load, so timing differences cannot be attributed solely to pooling or caching.
- A and B paused six seconds between requests and measured 25, 50 and 100 users in sequence. C paused two seconds, then reduced the population from 100 to 25 after the first window drained.
- Published windows ran for 30 seconds plus completion of outstanding requests. The request deadline was 15 seconds. A status of 0 in the test output indicates client I/O failure, including timeout. Latencies include HTTP 200 responses only. The load harness checks HTTP status, not each response body. Functional tests separately check returned data.

## Measurements

All latencies in milliseconds. The p95 column is the time within which 95% of successful requests to that endpoint finished. Overall throughput includes session checks. Session checks are much faster than Data calls, so total throughput alone overstates the capacity for report browsing.

| Run | Window | Sessions | Requests | Errors | Requests/s | Session p95 | Dashboard p95 | Data p50 | Data p95 | Data p99 |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| A | baseline-import | 50 | 550 | 0 | 8.11 | 15.0 | 35.7 | 15.2 | 387.4 | 710.8 |
| A | follow-up-import | 50 | 550 | 0 | 7.77 | 192.6 | 43.0 | 373.6 | 838.1 | 1032.6 |
| A | published | 25 | 125 | 0 | 4.16 | 5.2 | 13.9 | 231.3 | 290.1 | 300.3 |
| A | published | 50 | 250 | 0 | 8.31 | 5.4 | 10.0 | 169.0 | 208.1 | 246.4 |
| A | published | 100 | 500 | 0 | 16.61 | 271.4 | 713.8 | 208.8 | 1528.9 | 1722.1 |
| B | published | 25 | 125 | 0 | 4.15 | 9.2 | 17.0 | 155.4 | 180.7 | 193.2 |
| B | published | 50 | 250 | 0 | 8.31 | 6.1 | 12.3 | 155.1 | 172.7 | 186.5 |
| B | published | 100 | 500 | 0 | 16.63 | 7.0 | 16.7 | 179.2 | 364.9 | 1494.2 |
| C | published | 100 | 1397 | 0 | 46.40 | 8.0 | 16.7 | 161.6 | 245.5 | 273.4 |
| C | published | 25 | 350 | 0 | 11.63 | 5.7 | 9.5 | 152.0 | 162.4 | 170.3 |
All 4,597 measured requests returned HTTP 200. Every published window drained to zero active and waiting pool connections. In C, all 467 server-side Data searches in the 100-session window completed in under 300 ms. The variation across runs means that neither a guaranteed one-second response nor a failing user count has been established.

In A, the initial and follow-up uploads took 67.53 s and 70.58 s. The harness verified open counts, report mapping and reconciliation, then generated and checked a 150,123-row Excel file in the test environment. Generation took 8.63 s. In B and C, initial uploads took 35.46 s and 33.13 s with no overlapping simulated traffic.

Logs in the local build directory are temporary. Run names are securityControls, resilienceA, resilienceB and resilienceC under vapt-management-web-service/target. The backend entry point was [LargeReportUploadIntegrationTest](../src/test/java/com/company/vapt/ingestion/LargeReportUploadIntegrationTest.java) with the upload and HTTP load flags enabled. A enabled HTTP overlap. B and C enabled baseline-only mode and used the settings listed above.

## Interpretation and next checks

1. Data paging is the first performance priority. At 100 sessions, 24 of 167 completed Data searches in A and 4 of 167 in B spent at least one second inside the service. In one correlated A request, the Data service took 1,646 ms out of 1,648 ms server HTTP time. This isolates the delay to the data path but does not identify the exact SQL statement. Add independent timers for connection acquisition, scoped page fetch, count, workflow lookups and result mapping in [FindingWorkspaceService](../src/main/java/com/company/vapt/finding/service/FindingWorkspaceService.java) and [FindingReadRepository](../src/main/java/com/company/vapt/finding/repository/FindingReadRepository.java) before changing indexes or increasing pool size.
2. [UploadApiLoad](../src/test/java/com/company/vapt/ingestion/UploadApiLoad.java) prints non-200 totals but does not assert them during each wave. Require both a zero-error result and per-endpoint latency limits in performance CI. The build status alone is insufficient.
3. Repeat on a staging environment with enterprise TLS, production storage and database durability, real scope distribution, report histories, concurrent edits and long sessions. Include Comments, user dashboards, Executive Summary and concurrent exports before setting a user capacity. The local embedded database used fsync and synchronous_commit off, so restart durability and production throughput are unverified.
4. Before deployment, run an approved dependency scan against current advisories and verify environment-specific access policies, file permissions, retention and recovery. This review used existing functional security tests and local reliability checks. It did not include penetration testing.
