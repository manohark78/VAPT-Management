-- Preserve finding comment creation, edits and deletion as an append-only audit history.
ALTER TABLE finding_comment ADD COLUMN updated_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE finding_comment ADD COLUMN deleted BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE finding_comment_revision (
    id UUID PRIMARY KEY,
    comment_id UUID NOT NULL,
    revision_number INTEGER NOT NULL,
    event_type VARCHAR(16) NOT NULL,
    revision_text TEXT NOT NULL,
    actor_user_id VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_finding_comment_revision_comment FOREIGN KEY (comment_id) REFERENCES finding_comment(id),
    CONSTRAINT uk_finding_comment_revision_number UNIQUE (comment_id, revision_number),
    CONSTRAINT chk_finding_comment_revision_event CHECK (event_type IN ('CREATED','EDITED','DELETED'))
);
CREATE INDEX idx_finding_comment_revision_comment_time ON finding_comment_revision(comment_id, revision_number);

-- Legacy group comments remain unchanged and are not silently assigned to individual findings.
