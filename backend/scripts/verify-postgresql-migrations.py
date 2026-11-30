#!/usr/bin/env python3
"""Verify PostgreSQL migrations mirror the shared history with CLOB mapped to TEXT."""
from pathlib import Path
import sys

migration_root = Path(__file__).resolve().parents[1] / "src/main/resources/db"
shared = migration_root / "migration"
postgresql = migration_root / "migration-postgresql"
shared_files = {p.name: p for p in shared.glob("V*.sql") if p.is_file()}
pg_files = {p.name: p for p in postgresql.glob("V*.sql") if p.is_file()}

errors = []
for name in sorted(shared_files.keys() - pg_files.keys()):
    errors.append(f"Missing PostgreSQL migration: {name}")
for name in sorted(pg_files.keys() - shared_files.keys()):
    errors.append(f"Unexpected PostgreSQL migration: {name}")
for name in sorted(shared_files.keys() & pg_files.keys()):
    shared_sql = shared_files[name].read_text(encoding="utf-8-sig").replace("CLOB", "TEXT").strip()
    pg_sql = pg_files[name].read_text(encoding="utf-8-sig").strip()
    if name == "V16__align_comment_revision_text_type.sql":
        expected_h2 = """-- V14 originally created this column as H2 TEXT (VARCHAR), while Hibernate
-- maps Length.LONG32 to CLOB on H2. Convert in place, preserving existing revisions.
ALTER TABLE finding_comment_revision
    ALTER COLUMN revision_text CLOB;""".strip()
        expected_pg = """-- Keep PostgreSQL's native large-text type aligned with Hibernate Length.LONG32.
ALTER TABLE finding_comment_revision
    ALTER COLUMN revision_text TYPE TEXT;""".strip()
        if shared_files[name].read_text(encoding="utf-8-sig").strip() != expected_h2:
            errors.append(f"Unexpected H2-specific migration content: {name}")
        if pg_sql != expected_pg:
            errors.append(f"Unexpected PostgreSQL-specific migration content: {name}")
    elif shared_sql != pg_sql:
        errors.append(f"Migration drift: {name}")

if errors:
    print("PostgreSQL migration verification FAILED:")
    print("\n".join(f" - {error}" for error in errors))
    sys.exit(1)

print(f"Verified {len(shared_files)} PostgreSQL migration copies; database-specific large-text definitions are explicitly allow-listed.")
