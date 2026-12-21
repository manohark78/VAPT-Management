package com.company.vapt.finding.repository;

import com.company.vapt.report.domain.ReportType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Clob;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/** Set-based, page-bounded comparison of four snapshots using per-report finding, batch-presence, and field-change tables. */
@Repository
public class FourSnapshotComparisonRepository {
    private static final List<String> VALUE_COLUMNS = List.of("source_values", "risk_rating", "risk_score",
            "compliance_status", "severity", "finding_type", "port", "results", "targets", "display_name",
            "app_tag", "ip_address", "application_name", "environment", "owned_by", "application_id",
            "remediation_date", "sla_due_at", "owner_email", "cm4", "cm5", "cm6",
            "plan_application_owner_1", "plan_application_owner_2", "asset", "public_facing_application", "enrichment_run_id");
    private final NamedParameterJdbcTemplate jdbc;

    public FourSnapshotComparisonRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long countIdentities(String section, List<UUID> batchIds, boolean admin, Long userId) {
        ReportType type = ReportType.valueOf(section);
        Long count = jdbc.queryForObject(withPivot(type, "select count(*) from pivot_rows"),
                parameters(batchIds, admin, userId), Long.class);
        return count == null ? 0 : count;
    }

    public List<Object[]> page(String section, List<UUID> batchIds, boolean admin, Long userId,
            int offset, int limit) {
        ReportType type = ReportType.valueOf(section);
        String findingTable = type.name() + "_finding";
        String changeTable = type.name() + "_finding_change_all";
        String batchTable = "import_" + type.name() + "_batch";

        StringBuilder select = new StringBuilder("select finding_id, identity_key");
        for (int i = 0; i < 4; i++) {
            select.append(",present_").append(i).append(",classification_").append(i);
        }
        select.append(" from pivot_rows order by identity_key limit :limit offset :offset");

        MapSqlParameterSource params = parameters(batchIds, admin, userId)
                .addValue("limit", limit).addValue("offset", offset);

        List<PivotHeader> headers = jdbc.query(withPivot(type, select.toString()), params, (rs, rowNum) -> {
            UUID findingId = rs.getObject("finding_id", UUID.class);
            String identityKey = rs.getString("identity_key");
            boolean[] present = new boolean[4];
            String[] classifications = new String[4];
            for (int i = 0; i < 4; i++) {
                present[i] = rs.getInt("present_" + i) == 1;
                classifications[i] = rs.getString("classification_" + i);
            }
            return new PivotHeader(findingId, identityKey, present, classifications);
        });
        if (headers.isEmpty()) return List.of();

        List<UUID> findingIds = headers.stream().map(PivotHeader::findingId).toList();
        Map<UUID, Map<String, String>> currentByFinding = new HashMap<>();
        String currentSql = "select id, " + String.join(", ", VALUE_COLUMNS) + " from " + findingTable + " where id in (:ids)";
        jdbc.query(currentSql, new MapSqlParameterSource("ids", findingIds), rs -> {
            UUID fid = rs.getObject("id", UUID.class);
            Map<String, String> vals = new HashMap<>();
            for (String col : VALUE_COLUMNS) {
                vals.put(col, textValue(rs.getObject(col)));
            }
            currentByFinding.put(fid, vals);
        });

        Map<UUID, Instant> batchTimes = new HashMap<>();
        jdbc.query("select id, coalesce(completed_at, created_at) as ts from " + batchTable + " where id in (:batchIds)",
                new MapSqlParameterSource("batchIds", batchIds), rs -> {
                    Timestamp ts = rs.getTimestamp("ts");
                    batchTimes.put(rs.getObject("id", UUID.class), ts == null ? Instant.EPOCH : ts.toInstant());
                });

        Map<UUID, Map<String, List<FieldChange>>> changesByFinding = new HashMap<>();
        String changeSql = "select c.finding_id, c.batch_id, c.field_name, c.old_value, coalesce(b.completed_at, b.created_at) as ts "
                + "from " + changeTable + " c join " + batchTable + " b on b.id=c.batch_id "
                + "where c.finding_id in (:ids) "
                + "order by coalesce(b.completed_at, b.created_at) asc, c.batch_id asc";
        jdbc.query(changeSql, new MapSqlParameterSource("ids", findingIds), rs -> {
            UUID fid = rs.getObject("finding_id", UUID.class);
            UUID bid = rs.getObject("batch_id", UUID.class);
            String field = rs.getString("field_name");
            String oldVal = textValue(rs.getObject("old_value"));
            Timestamp ts = rs.getTimestamp("ts");
            Instant at = ts == null ? Instant.EPOCH : ts.toInstant();
            changesByFinding.computeIfAbsent(fid, ignored -> new HashMap<>())
                    .computeIfAbsent(field, ignored -> new ArrayList<>())
                    .add(new FieldChange(bid, at, oldVal));
        });

        List<Object[]> rows = new ArrayList<>(headers.size());
        for (PivotHeader h : headers) {
            Object[] row = new Object[1 + 4 * (2 + VALUE_COLUMNS.size())];
            int idx = 0;
            row[idx++] = h.identityKey();
            Map<String, String> current = currentByFinding.getOrDefault(h.findingId(), Map.of());
            Map<String, List<FieldChange>> findingChanges = changesByFinding.getOrDefault(h.findingId(), Map.of());

            for (int i = 0; i < 4; i++) {
                boolean isPresent = h.present()[i];
                row[idx++] = isPresent;
                row[idx++] = h.classifications()[i];
                if (!isPresent) {
                    for (int ignored = 0; ignored < VALUE_COLUMNS.size(); ignored++) row[idx++] = null;
                } else {
                    UUID snapBatchId = batchIds.get(i);
                    Instant snapTime = batchTimes.getOrDefault(snapBatchId, Instant.EPOCH);
                    for (String col : VALUE_COLUMNS) {
                        row[idx++] = valueAtSnapshot(current.get(col), findingChanges.get(col), snapBatchId, snapTime);
                    }
                }
            }
            rows.add(row);
        }
        return rows;
    }

    public Counts counts(String section, List<UUID> batchIds, boolean admin, Long userId, boolean completeSnapshot) {
        ReportType type = ReportType.valueOf(section);
        String reconTable = type.name() + "_reconciliation_all";
        String batchTable = "import_" + type.name() + "_batch";
        // Resolution is a lifecycle decision recorded against the snapshot where the finding
        // was missing. Compare the last resolution with any later reopen through snapshot 4;
        // requiring the event to belong to s3 incorrectly hides resolutions from earlier snapshots.
        String snapshotCutoff = "(select coalesce(completed_at,created_at) from " + batchTable + " where id=:s3)";
        String resolvedAt = "(select max(e.occurred_at) from " + reconTable + " e where e.finding_id=pivot_rows.finding_id and e.event_type='RESOLVED' and e.occurred_at<=" + snapshotCutoff + ")";
        String reopenedAt = "(select max(e.occurred_at) from " + reconTable + " e where e.finding_id=pivot_rows.finding_id and e.event_type='REOPENED' and e.occurred_at<=" + snapshotCutoff + ")";
        String sql = "select coalesce(sum(case when present_3=1 and present_0+present_1+present_2=0 then 1 else 0 end),0) as new_count,"
                + "coalesce(sum(case when present_3=1 and present_0+present_1+present_2>0 then 1 else 0 end),0) as carried_count,"
                + "coalesce(sum(case when present_3=1 and present_2=0 and (present_0=1 or present_1=1) then 1 else 0 end),0) as returned_count,"
                + "coalesce(sum(case when :completeSnapshot=true and present_3=0 and present_0+present_1+present_2>0 and " + resolvedAt + " is not null and (" + reopenedAt + " is null or " + resolvedAt + ">" + reopenedAt + ") then 1 else 0 end),0) as resolved_count,"
                + "coalesce(sum(case when :completeSnapshot=true and present_3=0 and present_0+present_1+present_2>0 and (" + resolvedAt + " is null or (" + reopenedAt + " is not null and " + reopenedAt + ">=" + resolvedAt + ")) then 1 else 0 end),0) as pending_review_count,"
                + "coalesce(sum(case when classification_3='REOPENED' then 1 else 0 end),0) as reopened_count from pivot_rows";
        Map<String, Object> row = jdbc.queryForMap(withPivot(type, sql), parameters(batchIds, admin, userId)
                .addValue("completeSnapshot", completeSnapshot));
        return new Counts(number(row.get("new_count")), number(row.get("carried_count")), number(row.get("returned_count")),
                number(row.get("resolved_count")), number(row.get("pending_review_count")), number(row.get("reopened_count")));
    }

    private String withPivot(ReportType type, String select) {
        String findingTable = type.name() + "_finding";
        String presenceTable = type.name() + "_batch_presence_all";
        StringBuilder sql = new StringBuilder("with source_rows as (select f.id as finding_id, "
                + "concat('F:', cast(f.id as varchar)) as identity_key, p.batch_id, p.classification "
                + "from " + presenceTable + " p "
                + "join " + findingTable + " f on f.id=p.finding_id "
                + "where p.batch_id in (:batchIds) "
                + "and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId and ((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) or (s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId))) "
                + "), pivot_rows as (select finding_id, identity_key");
        for (int i = 0; i < 4; i++) {
            sql.append(",max(case when batch_id=:s").append(i)
                    .append(" and classification not in ('MISSING_FROM_COMPLETE_SNAPSHOT','RESOLVED') then 1 else 0 end) as present_").append(i)
                    .append(",max(case when batch_id=:s").append(i).append(" then classification end) as classification_").append(i);
        }
        return sql.append(" from source_rows group by finding_id, identity_key) ").append(select).toString();
    }

    private static String valueAtSnapshot(String currentValue, List<FieldChange> changes, UUID snapBatchId, Instant snapTime) {
        if (changes == null || changes.isEmpty()) return currentValue;
        for (FieldChange c : changes) {
            int timeCmp = c.batchTime().compareTo(snapTime);
            if (timeCmp > 0 || (timeCmp == 0 && c.batchId().compareTo(snapBatchId) > 0)) {
                return c.oldValue();
            }
        }
        return currentValue;
    }

    private static String textValue(Object value) {
        if (value == null) return null;
        if (value instanceof Clob clob) {
            try { return clob.getSubString(1, Math.toIntExact(clob.length())); }
            catch (SQLException | ArithmeticException e) { throw new IllegalStateException("Could not read field value", e); }
        }
        return Objects.toString(value);
    }

    private MapSqlParameterSource parameters(List<UUID> batchIds, boolean admin, Long userId) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("batchIds", batchIds).addValue("admin", admin).addValue("userId", userId);
        for (int i = 0; i < 4; i++) params.addValue("s" + i, batchIds.get(i));
        return params;
    }

    private static long number(Object value) { return value == null ? 0 : ((Number) value).longValue(); }

    public static List<String> valueColumns() { return VALUE_COLUMNS; }
    private record PivotHeader(UUID findingId, String identityKey, boolean[] present, String[] classifications) { }
    private record FieldChange(UUID batchId, Instant batchTime, String oldValue) { }
    public record Counts(long newFindings, long carriedFindings, long returnedFindings, long resolvedFindings,
            long pendingReview, long reopenedFindings) { }
}
