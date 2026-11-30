# Release and GitHub safety checklist

Run this checklist only after the developer has decided which changes belong in a release. The current working tree contains user work and should not be staged, cleaned or committed as a side effect of running these checks.

## Source and secret review

1. Inspect `git status --short`, `git diff`, and `git diff --cached`; ensure every staged file is intentionally part of the release.
2. Run `./scripts/release/check-release-safety.ps1 -BaseRef origin/main` from a clean clone/release worktree (replace the ref with the actual release base). It blocks a dirty tree, tracked local data/build/credential paths, missing ignore rules, and obvious private-key/credential assignments in the branch diff. It is a heuristic check, not a replacement for an approved secret scanner or human review.
3. Review generated frontend assets and fixtures. Include only synthetic data. Never include H2 files, PostgreSQL dumps, report uploads, environment files or real credentials.
4. Confirm the repository visibility, branch protection and reviewer settings with the repository owner. Do not push or commit from an implementation session without explicit release authorization.

## Build and acceptance record

- Record Java, Maven, Node/npm, H2 and PostgreSQL versions.
- Run the complete backend and frontend suites on disposable databases, then run the PostgreSQL migration/integration profile against a real disposable PostgreSQL instance.
- Resolve the reported ApplicationContext startup issue and verify the local H2 workflow on a disposable clone before touching any valuable local database.
- Complete Comments/Data, remediation, reconciliation, scope, export and import retry manual UAT; record each result separately from automated tests.
- Complete the Phase 6 backfill/row-parity/fault-recovery and rollback rehearsal before selecting `section` storage mode.
- Run synthetic 10K/100K/300K–400K workloads and record hardware, data shape, database, import throughput, p95/p99, query plans, heap/GC, disk and browser metrics. Do not infer an SLA from scripts or smaller runs.
- Execute paired database/upload restore drills using the scripts linked from `SECOND-LAPTOP-SETUP.md`.
- Verify a fresh GitHub clone builds and starts on the second laptop from the documented setup.

## Release decision

Do not describe the project as production-ready until every master-plan exit criterion has an executed result, the valuable database is protected, and required reviewers have accepted the recorded evidence.
