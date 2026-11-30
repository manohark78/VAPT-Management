package com.company.vapt.finding.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Set-based, page-bounded comparison of four snapshots from one physical report section. */
@Repository
public class FourSnapshotComparisonRepository {
    private static final List<String> VALUE_COLUMNS = List.of("source_values", "risk_rating", "risk_score",
            "compliance_status", "severity", "finding_type", "port", "results", "targets", "display_name",
            "app_tag", "ip_address", "application_name", "environment", "owned_by", "application_id",
            "remediation_date", "sla_due_at", "headcount_email", "cm4", "cm5", "cm6",
            "plan_application_owner_1", "plan_application_owner_2", "asset", "public_facing_application", "enrichment_run_id");
    private final NamedParameterJdbcTemplate jdbc;
    private final ObservationTableRegistry registry;

    public FourSnapshotComparisonRepository(NamedParameterJdbcTemplate jdbc, ObservationTableRegistry registry) {
        this.jdbc = jdbc;
        this.registry = registry;
    }

    public long countIdentities(String section, List<UUID> batchIds, boolean admin, Long userId) {
        String table = registry.tableFor(section);
        MapSqlParameterSource params = parameters(section, batchIds, admin, userId);
        Long count = jdbc.queryForObject(withPivot(table, "select count(*) from pivot_rows"), params, Long.class);
        return count == null ? 0 : count;
    }

    public List<Object[]> page(String section, List<UUID> batchIds, boolean admin, Long userId,
            int offset, int limit) {
        String table = registry.tableFor(section);
        StringBuilder select = new StringBuilder("select identity_key");
        for (int i = 0; i < 4; i++) {
            select.append(",present_").append(i).append(",classification_").append(i);
            for (String column : VALUE_COLUMNS) select.append(',').append(column).append('_').append(i);
        }
        select.append(" from pivot_rows order by identity_key limit :limit offset :offset");
        MapSqlParameterSource params = parameters(section, batchIds, admin, userId)
                .addValue("limit", limit).addValue("offset", offset);
        return jdbc.query(withPivot(table, select.toString()), params, (rs, rowNum) -> {
            Object[] row = new Object[1 + 4 * (2 + VALUE_COLUMNS.size())];
            int index = 0;
            int column = 1;
            row[index++] = rs.getString(column++);
            for (int i = 0; i < 4; i++) {
                row[index++] = rs.getInt(column++) == 1;
                row[index++] = rs.getString(column++);
                for (int ignored = 0; ignored < VALUE_COLUMNS.size(); ignored++) row[index++] = rs.getString(column++);
            }
            return row;
        });
    }

    public Counts counts(String section, List<UUID> batchIds, boolean admin, Long userId, boolean completeSnapshot) {
        String table = registry.tableFor(section);
        String sql = "select coalesce(sum(case when present_3=1 and present_0+present_1+present_2=0 then 1 else 0 end),0) as new_count,"
                + "coalesce(sum(case when present_3=1 and present_0+present_1+present_2>0 then 1 else 0 end),0) as carried_count,"
                + "coalesce(sum(case when present_3=1 and present_2=0 and (present_0=1 or present_1=1) then 1 else 0 end),0) as returned_count,"
                + "coalesce(sum(case when :completeSnapshot=true and present_3=0 and present_0+present_1+present_2>0 and finding_id is not null and exists (select 1 from finding_event e where e.finding_id=pivot_rows.finding_id and e.import_batch_id=:s3 and e.event_type='RESOLVED') then 1 else 0 end),0) as resolved_count,"
                + "coalesce(sum(case when :completeSnapshot=true and present_3=0 and present_0+present_1+present_2>0 and (finding_id is null or not exists (select 1 from finding_event e where e.finding_id=pivot_rows.finding_id and e.import_batch_id=:s3 and e.event_type='RESOLVED')) then 1 else 0 end),0) as pending_review_count,"
                + "coalesce(sum(case when classification_3='REOPENED' then 1 else 0 end),0) as reopened_count from pivot_rows";
        Map<String, Object> row = jdbc.queryForMap(withPivot(table, sql), parameters(section, batchIds, admin, userId)
                .addValue("completeSnapshot", completeSnapshot));
        return new Counts(number(row.get("new_count")), number(row.get("carried_count")), number(row.get("returned_count")),
                number(row.get("resolved_count")), number(row.get("pending_review_count")), number(row.get("reopened_count")));
    }

    private String withPivot(String table, String select) {
        StringBuilder sql = new StringBuilder("with source_rows as (select case when o.finding_id is not null then concat('F:',cast(o.finding_id as varchar)) "
                + "when r.source_identity is not null then concat('U:',r.source_identity) else concat('R:',cast(o.id as varchar)) end as identity_key, "
                + "o.import_batch_id, o.finding_id, o.classification");
        for (String column : VALUE_COLUMNS) sql.append(",cast(o.").append(column).append(" as varchar) as ").append(column);
        sql.append(" from ").append(table).append(" o left join report_import_record r on r.id=o.report_import_record_id ")
                .append("where o.report_section_id=:section and o.import_batch_id in (:batchIds) ")
                .append("and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId and ((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) or (s.application_name is not null and lower(s.application_name)=lower(o.application_name))))) ")
                // Close source_rows before declaring the pivot CTE.
                .append(") , pivot_rows as (select identity_key");
        for (int i = 0; i < 4; i++) {
            sql.append(",max(case when import_batch_id=:s").append(i).append(" then 1 else 0 end) as present_").append(i)
                    .append(",max(case when import_batch_id=:s").append(i).append(" then classification end) as classification_").append(i);
            for (String column : VALUE_COLUMNS) {
                sql.append(",max(case when import_batch_id=:s").append(i).append(" then ").append(column)
                        .append(" end) as ").append(column).append('_').append(i);
            }
        }
        return sql.append(",finding_id from source_rows group by identity_key,finding_id) ").append(select).toString();
    }

    private MapSqlParameterSource parameters(String section, List<UUID> batchIds, boolean admin, Long userId) {
        MapSqlParameterSource params = new MapSqlParameterSource().addValue("section", section)
                .addValue("batchIds", batchIds).addValue("admin", admin).addValue("userId", userId);
        for (int i = 0; i < 4; i++) params.addValue("s" + i, batchIds.get(i));
        return params;
    }

    private static long number(Object value) { return value == null ? 0 : ((Number) value).longValue(); }

    public static List<String> valueColumns() { return VALUE_COLUMNS; }
    public record Counts(long newFindings, long carriedFindings, long returnedFindings, long resolvedFindings,
            long pendingReview, long reopenedFindings) { }
}
