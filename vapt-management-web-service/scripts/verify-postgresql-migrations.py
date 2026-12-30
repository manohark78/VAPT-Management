#!/usr/bin/env python3
"""Check that the PostgreSQL migration chain mirrors the current H2 schema."""
from pathlib import Path
import sys

migration_root = Path(__file__).resolve().parents[1] / "src/main/resources/db/migration"
h2 = migration_root / "h2"
postgresql = migration_root / "postgresql"
expected = {
    "V1__baseline.sql",
    "V2__cmdb_normalized_lookup.sql",
    "V3__performance_composite_indexes_h2.sql",
    "V4__historical_snapshot_archive_h2.sql",
}
expected_pg = {
    "V1__baseline.sql",
    "V2__cmdb_normalized_lookup.sql",
    "V3__performance_composite_indexes_postgresql.sql",
    "V4__historical_snapshot_archive_postgresql.sql",
}

errors = []
h2_files = {p.name: p for p in h2.glob("V*.sql")}
pg_files = {p.name: p for p in postgresql.glob("V*.sql")}
if set(h2_files) != expected:
    errors.append(f"Unexpected H2 migration set: {sorted(h2_files)}")
if set(pg_files) != expected_pg:
    errors.append(f"Unexpected PostgreSQL migration set: {sorted(pg_files)}")

shared_names = {
    "V1__baseline.sql": "V1__baseline.sql",
    "V2__cmdb_normalized_lookup.sql": "V2__cmdb_normalized_lookup.sql",
    "V3__performance_composite_indexes_h2.sql": "V3__performance_composite_indexes_postgresql.sql",
    "V4__historical_snapshot_archive_h2.sql": "V4__historical_snapshot_archive_postgresql.sql",
}
for h2_name, pg_name in shared_names.items():
    if h2_name not in h2_files or pg_name not in pg_files:
        continue
    h2_sql = h2_files[h2_name].read_text(encoding="utf-8-sig").strip()
    pg_sql = pg_files[pg_name].read_text(encoding="utf-8-sig").strip()
    if h2_name == "V2__cmdb_normalized_lookup.sql":
        h2_sql = h2_sql.replace("RANDOM_UUID()", "gen_random_uuid()")
    if h2_name in {"V3__performance_composite_indexes_h2.sql", "V4__historical_snapshot_archive_h2.sql"}:
        h2_sql = h2_sql.replace("(H2).", "(PostgreSQL).", 1)
    if h2_sql != pg_sql:
        errors.append(f"Dialect migration drift: {h2_name} vs {pg_name}")

if errors:
    print("PostgreSQL migration verification FAILED:")
    print("\n".join(f" - {error}" for error in errors))
    sys.exit(1)

print("Verified all four H2/PostgreSQL migration pairs; only the UUID function differs.")
