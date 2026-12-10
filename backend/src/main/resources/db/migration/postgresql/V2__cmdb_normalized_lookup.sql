CREATE TABLE cmdb_normalized_lookup (
 id UUID DEFAULT gen_random_uuid() PRIMARY KEY, version_id UUID NOT NULL, dataset_key VARCHAR(40) NOT NULL,
 field_name VARCHAR(80) NOT NULL, value_hash VARCHAR(64) NOT NULL,
 normalized_value VARCHAR(4096) NOT NULL, record_id UUID NOT NULL, source_row_number INTEGER NOT NULL
);
CREATE INDEX idx_cmdb_lookup_hash ON cmdb_normalized_lookup(version_id, field_name, value_hash);
CREATE INDEX idx_cmdb_lookup_record ON cmdb_normalized_lookup(version_id, record_id);CREATE UNIQUE INDEX uq_cmdb_lookup_key ON cmdb_normalized_lookup(version_id,field_name,value_hash,record_id);
