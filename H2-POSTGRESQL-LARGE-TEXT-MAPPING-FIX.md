# VAPT Management — H2 / PostgreSQL Large-Text Mapping Fix

## Root cause

The shared H2 Flyway migrations create several long-text columns as `CLOB`. The JPA entities had explicit `columnDefinition = "TEXT"` mappings. That hard-codes a SQL type name and causes Hibernate schema validation to compare the H2 `CLOB` column with an entity mapping expecting `TEXT` / `VARCHAR`.

The reverse portability issue also existed: `ImportBatch.errorDetails` used `@Lob`. Hibernate treats `@Lob` as JDBC large-object handling; PostgreSQL maps CLOBs to OID, whereas this project's PostgreSQL migration intentionally creates the column as `TEXT`.

## Fix applied

Replaced all explicit `columnDefinition = "TEXT"` and the one String `@Lob` mapping in the large-text entities with Hibernate's database-aware length mapping:

```java
@Column(length = Length.LONG32)
private String largeText;
```

This tells Hibernate the maximum supported Java String size and lets the active dialect choose the database-native storage type:

- H2: `CLOB`
- PostgreSQL: `TEXT`

This is the portable mapping recommended by Hibernate for very large strings. It avoids using `@Lob` merely to request a `TEXT` column.

## Entities updated

- `CmdbRecord.valuesJson`
- `CmdbVersion.mappingJson`, `inspectionJson`, `profileJson`, `diagnosticsJson`
- `CmdbRecordLookup.normalizedValue`
- `ReportRecordEnrichment.originalTarget`, `enrichedValuesJson`, `candidateDetailsJson`
- `FindingObservation.sourceValues`, `results`, `targets`
- `FindingComment.commentText`
- `FindingRca.narrative`
- `FindingCommentRevision.text`
- `ReportImportRecord.sourceValues`
- `ImportBatch.errorDetails`

## Migration and data safety

- No existing Flyway migration was modified.
- No new schema migration is required for this mapping correction.
- Existing H2 `CLOB` columns and their data are preserved.
- PostgreSQL migrations continue to use `TEXT`.
- The PostgreSQL migration verification script was corrected to inspect `db/migration-postgresql` (not the obsolete nested `db/migration/postgresql` path).

## Static checks performed

- Confirmed there are no remaining `columnDefinition = "TEXT"` or `@Lob` String mappings in the backend main Java sources.
- Confirmed both migration trees contain matching V1–V15 versions.
- Ran `scripts/verify-postgresql-migrations.py`: 15 PostgreSQL migration copies verified; expected difference is H2 `CLOB` to PostgreSQL `TEXT`.
- Confirmed H2 default Flyway location is `classpath:db/migration` and PostgreSQL profile location is `classpath:db/migration-postgresql`.

## Local verification required

From the backend directory, stop the running application and run:

```bash
mvn clean test
mvn spring-boot:run
```

`mvn clean` is important because it removes stale `target/classes` resources from previous ZIPs, including an old nested `db/migration/postgresql` directory if one was copied previously.

Do not delete the existing H2 database file. Start with the normal `dev` profile. The test profile also uses H2 and `ddl-auto: validate`.

A real PostgreSQL instance is still required before claiming production database compatibility has been integration-tested.
