CREATE TABLE cmdb_lookup_index_progress (
    version_id UUID PRIMARY KEY REFERENCES cmdb_version(id) ON DELETE CASCADE,
    last_source_row_number INTEGER NOT NULL DEFAULT 0,
    indexed_record_count BIGINT NOT NULL DEFAULT 0,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_cmdb_lookup_index_progress_cursor CHECK (last_source_row_number >= 0),
    CONSTRAINT chk_cmdb_lookup_index_progress_count CHECK (indexed_record_count >= 0)
);
