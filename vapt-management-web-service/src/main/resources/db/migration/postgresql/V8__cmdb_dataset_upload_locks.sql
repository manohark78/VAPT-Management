-- Stable lock rows make CMDB draft creation safe even before a dataset has any versions.
CREATE TABLE cmdb_dataset_upload_lock (
    dataset_key VARCHAR(40) PRIMARY KEY
);

INSERT INTO cmdb_dataset_upload_lock (dataset_key) VALUES
    ('SERVER'),
    ('NETWORK'),
    ('GCP'),
    ('APPLICATION_INVENTORY'),
    ('OWNER_EMAIL_MAPPING');

CREATE INDEX idx_cmdb_batch_effective_date
    ON cmdb_import_batch (dataset_key, effective_date, status);

CREATE INDEX idx_cmdb_batch_dataset_status
    ON cmdb_import_batch (dataset_key, status);
