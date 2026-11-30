# H2 comment revision type correction (V16)

## Root cause

The V14 H2 migration created `finding_comment_revision.revision_text` as `TEXT`, which H2 exposes to JDBC/Hibernate as `VARCHAR`. The entity maps the property with `@Column(length = Length.LONG32)`. Hibernate 7 maps `Length.LONG32` to `CLOB` on H2 and `TEXT` on PostgreSQL, so schema validation failed on H2.

## Safe correction

Do not edit V14: it may already be recorded as applied in the local H2 database. V16 converts the existing H2 column in place:

```sql
ALTER TABLE finding_comment_revision
    ALTER COLUMN revision_text CLOB;
```

This keeps the data and the Flyway history intact. The PostgreSQL V16 equivalent keeps the column as PostgreSQL `TEXT`.

## Applying

1. Stop the application.
2. Back up `backend/data` (or the actual configured H2 database directory).
3. Replace project source with this checkpoint, preserving the existing data/storage directories.
4. Delete only `backend/target` or run `mvn clean`.
5. Run `mvn test`, then start the normal `dev` profile.
6. Confirm Flyway applies V16 and Hibernate starts without schema-validation errors.

Do not delete the H2 database, run `flyway clean`, or change `ddl-auto` to `update`.
