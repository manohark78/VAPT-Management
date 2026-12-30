# PostgreSQL index register

Updated from the clean PostgreSQL 18.7 V25 inventory through migration V29. The 520 public-schema indexes across 153 indexed tables include 129 primary keys, 106 other unique indexes and 285 ordinary indexes. By access method there are 514 B-trees and six GIN indexes.

The secondary identity index excludes nulls (UID in AppSec, Record Id elsewhere). The primary identity remains a full unique B-tree.

See [every physical index and its SQL](postgresql-indexes.csv) or the [architect walkthrough](../../ARCHITECT-WALKTHROUGH.md). Each row below groups names by replacing the report identifier with `{s}`. A count of six means one per report. PostgreSQL truncates some long names differently. PK means primary key. Uses describe supported operations, not measured planner choices.

| Index or family | Count | Class | Purpose |
|---|---:|---|---|
| `{s}_comment_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `{s}_comment_revision_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `{s}_enrichment_lineage_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `{s}_enrichment_links_finding_id_idx` | 6 | INDEX | Trace an individual finding to its source rows. |
| `{s}_enrichment_links_pkey` | 6 | PK | Enforce row identity and support direct lookup by batch_id, source_row_number. |
| `{s}_finding_change_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `{s}_finding_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `{s}_finding_totals_array_array1_idx` | 6 | INDEX | Match scope and owner aliases against grouped totals using array overlap. |
| `{s}_open_paging` | 6 | INDEX | Page open findings in updated-time and ID order. |
| `{s}_rca_latest` | 6 | INDEX | Choose the latest RCA submission for a reopen event. |
| `{s}_rca_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `{s}_rca_reopens` | 6 | INDEX | Scan only reopen events by time and ID for RCA processing. |
| `{s}_reconciliation_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `{s}_remediation_act_finding_id_created_at_id_idx` | 2 | INDEX | Choose the latest action per finding with an ID tie-breaker. |
| `{s}_remediation_action_finding_id_created_at_id_idx` | 4 | INDEX | Choose the latest action per finding with an ID tie-breaker. |
| `{s}_remediation_action_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `{s}_stage_batch_id_record_id_idx` | 1 | INDEX | Match AppSec staging rows by batch and Record Id. |
| `{s}_stage_batch_id_source_uid_idx` | 5 | INDEX | Match staging rows by batch and UID. |
| `{s}_stage_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `app_user_email_key` | 1 | UNIQUE | Enforce one account per stored email and support sign-in lookup. |
| `app_user_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `application_inventory_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `asset_inventory_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `audit_event_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `candidate_{s}__finding_id_batch_id_field_nam_key` | 2 | UNIQUE | Prevent duplicate candidate changes for a finding, batch and field. |
| `candidate_{s}_batch_presence_pkey` | 6 | PK | Enforce row identity and support direct lookup by finding_id, batch_id. |
| `candidate_{s}_find_finding_id_batch_id_field_nam_key` | 1 | UNIQUE | Prevent duplicate candidate changes for a finding, batch and field. |
| `candidate_{s}_finding_chan_finding_id_batch_id_field_nam_key` | 2 | UNIQUE | Prevent duplicate candidate changes for a finding, batch and field. |
| `candidate_{s}_finding_change_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `candidate_{s}_finding_finding_id_batch_id_field_nam_key` | 1 | UNIQUE | Prevent duplicate candidate changes for a finding, batch and field. |
| `candidate_{s}_finding_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `candidate_{s}_finding_record_id_idx` | 6 | UNIQUE | Enforce candidate Record Id uniqueness before publication. |
| `candidate_{s}_finding_uid_idx` | 6 | UNIQUE | Enforce candidate UID uniqueness before publication. |
| `candidate_{s}_reconciliation_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `cmdb_refresh_pkey` | 1 | PK | Look up the latest refresh and serialize status changes. |
| `cmdb_mapping_delta_pkey` | 1 | PK | Stage each changed finding once per refresh and section. |
| `cmdb_mapping_finding` | 1 | INDEX | Reconstruct a finding’s ownership history and rollback events. |
| `cmdb_dataset_upload_lock_pkey` | 1 | PK | Enforce row identity and support direct lookup by dataset_key. |
| `cmdb_import_batch_completed_at_idx` | 1 | INDEX | Find old CMDB sources whose purge marker is still empty. |
| `cmdb_import_batch_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `cmdb_normalized_lookup_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `dashboard_summary_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `flyway_schema_history_pk` | 1 | PK | Enforce row identity and support direct lookup by installed_rank. |
| `flyway_schema_history_s_idx` | 1 | INDEX | Filter Flyway migration records by success flag. |
| `idx_{s}_app_lower` | 6 | INDEX | Match application names case-insensitively. |
| `idx_{s}_batch_active` | 6 | INDEX | Find the active report and its completion time. |
| `idx_{s}_batch_created` | 6 | INDEX | List imports by creation time. |
| `idx_{s}_presence_archive_page` | 6 | INDEX | Retrieve archived presence by batch and finding for Data pages. |
| `idx_{s}_batch_presence_archive_time` | 6 | INDEX | Select archived presence by archive time. |
| `idx_{s}_batch_report_timeline` | 6 | INDEX | Retrieve report versions by status, date, completion time and ID. |
| `idx_{s}_batch_stage_batch` | 6 | INDEX | Load the stage history of a batch. |
| `idx_{s}_batch_status` | 6 | INDEX | Select queued imports by status and creation time. |
| `idx_{s}_change_batch` | 6 | INDEX | Retrieve field changes for an import. |
| `idx_{s}_comment_finding` | 6 | INDEX | Read a finding's comment timeline. |
| `idx_{s}_comment_latest_active` | 6 | INDEX | Pick the latest undeleted comment with ID as a tie-breaker. |
| `idx_{s}_comment_revision_time` | 6 | INDEX | Order revisions within a comment. |
| `idx_{s}_comment_scope` | 6 | INDEX | Locate comments by IP, application, tag and time. |
| `idx_{s}_enrichment_run_v5` | 6 | INDEX | Page enrichment output by run and source row. |
| `idx_{s}_finding_change_archive_batch` | 6 | INDEX | Read archived changes by batch. |
| `idx_{s}_finding_change_archive_time` | 6 | INDEX | Select archived changes by archive time. |
| `idx_{s}_finding_dashboard_perf` | 6 | INDEX | Filter dashboard counts by lifecycle and risk with an update-time range. |
| `idx_{s}_finding_last_seen_perf` | 6 | INDEX | Find rows last seen in a given batch by lifecycle state. |
| `idx_{s}_finding_open_v5` | 6 | INDEX | Filter open findings by severity for AppSec or risk and compliance elsewhere. |
| `idx_{s}_finding_scope` | 6 | INDEX | Narrow to an IP, application and tag for drill-down. |
| `idx_{s}_finding_updated_v5` | 6 | INDEX | Order finding pages by update time with a stable ID tie-breaker. |
| `idx_{s}_ip_lower` | 6 | INDEX | Match normalized IP addresses. |
| `idx_{s}_lineage_batch` | 6 | INDEX | Trace the enrichment runs associated with a batch. |
| `idx_{s}_lineage_finding` | 6 | INDEX | Trace a finding back to enrichment runs. |
| `idx_{s}_open_remediation_group` | 6 | INDEX | Find open remediation groups by tag and risk or AppSec record and severity. |
| `idx_{s}_owner_email_lower` | 6 | INDEX | Match owner email after trimming and lowercasing. |
| `idx_{s}_presence_batch` | 6 | INDEX | Count finding classifications for a report date. |
| `idx_{s}_rca_finding` | 6 | INDEX | Read RCA submissions in time order for a finding. |
| `idx_{s}_recon_batch_timeline_perf` | 6 | INDEX | Read the time sequence for a batch and event type. |
| `idx_{s}_recon_finding_time` | 6 | INDEX | Read a finding's lifecycle events in time order. |
| `idx_{s}_reconciliation_archive_batch` | 6 | INDEX | Retrieve archived lifecycle events by batch. |
| `idx_{s}_reconciliation_archive_time` | 6 | INDEX | Select archived lifecycle events by archive time. |
| `idx_{s}_remediation_finding` | 6 | INDEX | Retrieve the remediation timeline of a finding. |
| `idx_{s}_stage_batch` | 6 | INDEX | Read or clear staged rows for one batch. |
| `idx_activation_user` | 1 | INDEX | Find a user's outstanding activation tokens. |
| `idx_application_id` | 1 | INDEX | Find an application inventory row by application ID. |
| `idx_application_version` | 1 | INDEX | Read application inventory rows for one CMDB version. |
| `idx_asset_hostname` | 1 | INDEX | Find assets by type and host name. |
| `idx_asset_ip` | 1 | INDEX | Find assets by type and IP address. |
| `idx_asset_version` | 1 | INDEX | Select an inventory dataset and version. |
| `idx_audit_action` | 1 | INDEX | Filter audit history by action. |
| `idx_audit_correlation` | 1 | INDEX | Trace one request across audit events. |
| `idx_audit_report_time` | 1 | INDEX | Read audit events for one report type and time range. |
| `idx_audit_timestamp` | 1 | INDEX | Read audit events by time. |
| `idx_cmdb_batch_dataset_status` | 1 | INDEX | Find a dataset's imports by status. |
| `idx_cmdb_batch_dataset_time` | 1 | INDEX | List a dataset's version history by creation time. |
| `idx_cmdb_batch_effective_date` | 1 | INDEX | Find the matching CMDB snapshot for a dataset, date and status. |
| `idx_cmdb_batch_status` | 1 | INDEX | Locate CMDB imports in a processing state. |
| `idx_cmdb_lookup_hash` | 1 | INDEX | Resolve a normalized field value in a pinned CMDB version. |
| `idx_cmdb_lookup_record` | 1 | INDEX | Retrieve lookup keys for one version and record. |
| `idx_dashboard_summary_lookup` | 1 | INDEX | Read stored metrics for a report and snapshot time. |
| `idx_owner_email` | 1 | INDEX | Find owner directory mappings by email. |
| `idx_owner_version` | 1 | INDEX | Load owner mappings for a directory version. |
| `idx_report_export_job_owner` | 1 | INDEX | List a requester's export jobs newest first. |
| `idx_report_export_job_queue` | 1 | INDEX | Find export jobs by status and queue time. |
| `idx_sla_policy_enabled` | 1 | INDEX | Find enabled SLA rules by report and risk. |
| `idx_user_scope_application` | 1 | INDEX | Find explicit grants by application. |
| `idx_user_scope_ip` | 1 | INDEX | Find explicit grants by IP. |
| `idx_user_scope_lookup` | 1 | INDEX | Find assigned IP and application pairs for a user. |
| `idx_user_scope_user` | 1 | INDEX | Retrieve a user's explicit grants. |
| `import_{s}_batch_active_lock_key` | 6 | UNIQUE | Prevent duplicate non-null active lock values within a report section. |
| `import_{s}_batch_completed_at_idx` | 6 | INDEX | Locate old report files awaiting source cleanup. |
| `import_{s}_batch_date_hash_lock_key` | 6 | UNIQUE | Prevent a duplicate locked file hash on the same report date. |
| `import_{s}_batch_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `import_{s}_batch_stage_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `owner_email_mapping_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `pk_{s}_batch_presence` | 6 | PK | Enforce row identity and support direct lookup by finding_id, batch_id. |
| `previous_{s}_finding_pkey` | 6 | PK | Enforce row identity and support direct lookup by id. |
| `previous_{s}_finding_record_id_idx` | 6 | UNIQUE | Keep Record Id unique in the rollback copy. |
| `previous_{s}_finding_uid_idx` | 6 | UNIQUE | Keep UID unique in the rollback copy. |
| `report_export_job_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `report_notice_due` | 1 | INDEX | Find due pending or in-flight report notifications. |
| `report_notice_pkey` | 1 | PK | Enforce row identity and support direct lookup by batch_id, kind, recipient_id. |
| `report_publication_pkey` | 1 | PK | Enforce row identity and support direct lookup by section_id. |
| `report_run_batch` | 1 | INDEX | Find processing runs by batch. |
| `report_run_index_pkey` | 1 | PK | Enforce row identity and support direct lookup by run_id. |
| `sla_policy_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `spring_session_attributes_pk` | 1 | PK | Enforce row identity and support direct lookup by session_primary_id, attribute_name. |
| `spring_session_ix1` | 1 | UNIQUE | Enforce unique session IDs and support session retrieval. |
| `spring_session_ix2` | 1 | INDEX | Locate expired JDBC sessions for cleanup. |
| `spring_session_ix3` | 1 | INDEX | Find sessions by authenticated principal. |
| `spring_session_pk` | 1 | PK | Enforce row identity and support direct lookup by primary_id. |
| `uq_{s}_batch_stage` | 6 | UNIQUE | Keep one status row per batch and processing stage. |
| `uq_{s}_change_field` | 6 | UNIQUE | Allow only one change per finding, batch and field. |
| `uq_{s}_comment_revision` | 6 | UNIQUE | Enforce one version number per comment. |
| `uq_{s}_finding_record_id` | 6 | UNIQUE | Enforce uniqueness of non-null Record Id values within the table. |
| `uq_{s}_finding_uid` | 6 | UNIQUE | Enforce uniqueness of non-null UID values within the table. |
| `uq_{s}_lineage_target` | 6 | UNIQUE | Prevent duplicate target ordinals for a source row within a run. |
| `uq_{s}_stage_row` | 6 | UNIQUE | Enforce one staged row per batch and source row number. |
| `uq_application_inventory_row` | 1 | UNIQUE | Prevent duplicate source row numbers in an application inventory version. |
| `uq_asset_inventory_row` | 1 | UNIQUE | Keep source row numbers unique within a dataset version. |
| `uq_cmdb_hash_lock` | 1 | UNIQUE | Prevent concurrent duplicate CMDB content locks. |
| `uq_cmdb_lookup_key` | 1 | UNIQUE | Prevent duplicate lookup entries for a field value and record. |
| `uq_comment_idem_{s}_comment` | 6 | UNIQUE | Prevent replay of the same non-null comment request key by an actor. |
| `uq_dashboard_summary` | 1 | UNIQUE | Enforce one stored metric per report, time and dimension. |
| `uq_owner_mapping_row` | 1 | UNIQUE | Prevent duplicate owner directory source rows within a version. |
| `uq_rca_active_reopen_{s}_rca` | 6 | UNIQUE | Limit a reopen event to one pending or approved RCA. |
| `uq_sla_policy` | 1 | UNIQUE | Keep one SLA rule per report and risk combination. |
| `user_activation_token_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |
| `user_activation_token_token_hash_key` | 1 | UNIQUE | Enforce token digest uniqueness and support activation lookup. |
| `user_scope_pkey` | 1 | PK | Enforce row identity and support direct lookup by id. |

## Recheck after migrating

Run this read-only query on the target database. Compare names and definitions with the CSV. Usage counters depend on the workload and the last statistics reset. Check representative plans before considering index removal.

```sql
SELECT t.relname AS table_name, i.relname AS index_name,
       x.indisprimary, x.indisunique, x.indisvalid, x.indisready,
       pg_get_indexdef(i.oid) AS definition, s.idx_scan, pg_relation_size(i.oid) AS bytes
FROM pg_index x JOIN pg_class i ON i.oid = x.indexrelid
JOIN pg_class t ON t.oid = x.indrelid
JOIN pg_namespace n ON n.oid = t.relnamespace
LEFT JOIN pg_stat_user_indexes s ON s.indexrelid = i.oid
WHERE n.nspname = 'public'
ORDER BY t.relname, i.relname;
```
