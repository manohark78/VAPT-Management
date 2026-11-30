-- Keep PostgreSQL's native large-text type aligned with Hibernate Length.LONG32.
ALTER TABLE finding_comment_revision
    ALTER COLUMN revision_text TYPE TEXT;
