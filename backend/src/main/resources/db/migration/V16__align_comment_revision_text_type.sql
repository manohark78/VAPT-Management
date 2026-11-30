-- V14 originally created this column as H2 TEXT (VARCHAR), while Hibernate
-- maps Length.LONG32 to CLOB on H2. Convert in place, preserving existing revisions.
ALTER TABLE finding_comment_revision
    ALTER COLUMN revision_text CLOB;
