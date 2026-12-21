package com.company.vapt.finding.repository;

import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.report.domain.ReportType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Clob;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * Report-isolated JDBC queries for workspace data, dashboards, comments hierarchy, and point-in-time history.
 * Table names are strictly derived from canonical {@link ReportType} enums.
 */
@Repository
public class FindingReadRepository {
    private static final Logger log = LoggerFactory.getLogger(FindingReadRepository.class);

    private static final Map<String, String> AGGREGATABLE_COLUMNS = Map.of(
            "riskRating", "f.risk_rating",
            "complianceStatus", "f.compliance_status",
            "applicationName", "f.application_name",
            "appTag", "f.app_tag",
            "environment", "f.environment",
            "riskScore", "f.risk_score",
            "severity", "f.severity",
            "asset", "f.asset",
            "publicFacingApplication", "f.public_facing_application"
    );

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "riskRating", "f.risk_rating",
            "severity", "f.severity",
            "appTag", "f.app_tag",
            "applicationName", "f.application_name",
            "ipAddress", "f.ip_address",
            "environment", "f.environment",
            "sourceRecord.sourceRowNumber", "f.created_at",
            "observedAt", "f.updated_at"
    );

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json = JsonMapper.builder().build();

    private static String findingProjection(ReportType type) {
        return "f.id, f.uid, f.record_id, f.last_seen_batch_id, f.lifecycle_state, f.updated_at, "
                + "f.finding_type, f.port, f.risk_score, f.risk_rating, f.compliance_status, f.severity, "
                + "f.results, f.targets, f.display_name, f.app_tag, f.ip_address, f.application_name, "
                + "f.environment, f.owned_by, f.application_id, f.owner_email, f.cm4, f.cm5, f.cm6, "
                + "f.plan_application_owner_1, f.plan_application_owner_2, f.source_values, f.asset, "
                + "f.public_facing_application, "
                + (type == ReportType.appsec_findings_pt ? "f.record_id" : "f.uid") + " as resolved_identity";
    }

    public FindingReadRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, List<String>> filterOptions(String sectionId, boolean admin, Long userId) {
        ReportType type = ReportType.valueOf(sectionId);
        String table = type.name() + "_finding";
        String scope = " and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId)))";
        MapSqlParameterSource params = new MapSqlParameterSource("admin", admin).addValue("userId", userId);
        Map<String, List<String>> result = new LinkedHashMap<>();
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("applications", "f.application_name");
        columns.put("appTags", type == ReportType.appsec_findings_pt ? "f.record_id" : "f.app_tag");
        columns.put("riskRatings", type == ReportType.appsec_findings_pt ? "f.severity" : "f.risk_rating");
        columns.put("complianceStatuses", "f.compliance_status");
        columns.forEach((key, column) -> result.put(key, jdbc.query(
                "select distinct " + column + " from " + table + " f where " + column
                        + " is not null and trim(" + column + ")<>''" + scope + " order by " + column,
                params, (rs, row) -> rs.getString(1))));
        return result;
    }

    public Page<FindingRowDto> findCurrentPage(String sectionId, boolean admin, Long userId,
            String ip, String application, String appTag, String riskRating, String compliance,
            String environment, String query, String severity, String sortBy, String direction, Pageable pageable) {
        ReportType type = ReportType.valueOf(sectionId);
        String findingTable = type.name() + "_finding";
        String presenceTable = type.name() + "_batch_presence_all";
        String identityExpr = type == ReportType.appsec_findings_pt ? "f.record_id" : "f.uid";
        String tagExpr = type == ReportType.appsec_findings_pt ? "f.record_id" : "f.app_tag";

        String where = "where f.lifecycle_state='OPEN' "
                + "and (cast(:ip as varchar) is null or lower(f.ip_address)=lower(cast(:ip as varchar))) "
                + "and (cast(:application as varchar) is null or lower(f.application_name)=lower(cast(:application as varchar))) "
                + "and (cast(:appTag as varchar) is null or lower(" + tagExpr + ")=lower(cast(:appTag as varchar))) "
                + "and (cast(:riskRating as varchar) is null or lower(f.risk_rating)=lower(cast(:riskRating as varchar))) "
                + "and (cast(:severity as varchar) is null or lower(f.severity)=lower(cast(:severity as varchar))) "
                + "and (cast(:compliance as varchar) is null or lower(f.compliance_status)=lower(cast(:compliance as varchar))) "
                + "and (cast(:environment as varchar) is null or lower(f.environment)=lower(cast(:environment as varchar))) "
                + "and (cast(:query as varchar) is null or lower(coalesce(f.display_name,'')) like concat('%',lower(cast(:query as varchar)),'%') "
                + "     or lower(coalesce(f.source_values,'')) like concat('%',lower(cast(:query as varchar)),'%') "
                + "     or lower(coalesce(" + identityExpr + ",'')) like concat('%',lower(cast(:query as varchar)),'%')) "
                + "and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId "
                + "     and ((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) "
                + "       or (s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId))) ";

        String sortCol = SORT_COLUMNS.getOrDefault(sortBy, "f.updated_at");
        String dir = "asc".equalsIgnoreCase(direction) ? "asc" : "desc";
        String orderBy = "order by " + sortCol + " " + dir + ", f.id asc";

        String dataSql = "select " + findingProjection(type) + ", p.classification as batch_classification "
                + "from " + findingTable + " f "
                + "left join " + presenceTable + " p on p.finding_id=f.id and p.batch_id=f.last_seen_batch_id "
                + where + orderBy + " limit :limit offset :offset";
        String countSql = "select count(*) from " + findingTable + " f " + where;

        MapSqlParameterSource params = filterParams(admin, userId, ip, application, appTag, riskRating, severity, compliance, environment, query)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());

        List<FindingRowDto> content = jdbc.query(dataSql, params, (rs, rowNum) -> mapFindingRow(rs));
        Long total = jdbc.queryForObject(countSql, params, Long.class);
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    public List<Object[]> aggregateColumn(String sectionId, String columnKey, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        String col = AGGREGATABLE_COLUMNS.get(columnKey);
        if (col == null) throw new IllegalArgumentException("Unsupported aggregate column: " + columnKey);
        ReportType type = ReportType.valueOf(sectionId);
        String sql = "select " + col + ", count(f.id) from " + type.name() + "_finding f "
                + "where f.lifecycle_state='OPEN' and " + dashboardFilterPredicate(false) + " group by " + col;
        return jdbc.query(sql, dashboardParams(admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing),
                (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
    }

    /** Aggregates the nine open-finding dashboard dimensions in one PostgreSQL grouping-sets scan. */
    public Map<String, List<Object[]>> aggregateOpenDashboardColumns(String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        ReportType type = ReportType.valueOf(sectionId);
        List<Map.Entry<String, String>> dimensions = AGGREGATABLE_COLUMNS.entrySet().stream()
                .sorted(Map.Entry.comparingByKey()).toList();
        String metricCase = dimensions.stream().map(e -> "when grouping(" + e.getValue() + ")=0 then '" + e.getKey() + "'")
                .collect(java.util.stream.Collectors.joining(" ", "case ", " else null end"));
        String valueCase = dimensions.stream().map(e -> "when grouping(" + e.getValue() + ")=0 then coalesce(cast(" + e.getValue() + " as varchar),'UNSPECIFIED')")
                .collect(java.util.stream.Collectors.joining(" ", "case ", " else null end"));
        String groupingSets = dimensions.stream().map(e -> "(" + e.getValue() + ")")
                .collect(java.util.stream.Collectors.joining(", "));
        String sql = "select " + metricCase + " as metric, " + valueCase + " as dimension_value, "
                + "count(*) filter (where f.lifecycle_state='OPEN') as finding_count from " + type.name() + "_finding f "
                + "where " + dashboardFilterPredicate(false)
                + "group by grouping sets (" + groupingSets + ") "
                + "having count(*) filter (where f.lifecycle_state='OPEN') > 0";
        long startedNanos = System.nanoTime();
        Map<String, List<Object[]>> result = new LinkedHashMap<>();
        dimensions.forEach(entry -> result.put(entry.getKey(), new ArrayList<>()));
        jdbc.query(sql, dashboardParams(admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing), rs -> {
            String metric = rs.getString("metric");
            List<Object[]> rows = result.get(metric);
            if (rows != null) rows.add(new Object[]{rs.getString("dimension_value"), rs.getLong("finding_count")});
        });
        long durationMs = Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L);
        if (durationMs > 500) {
            log.warn("operation=dashboard.aggregate event=slow_query reportType={} durationMs={} adminScope={} filtersPresent=application:{},appTag:{},riskRating:{},compliance:{},environment:{},asset:{},publicFacing:{}",
                    type.name(), durationMs, admin, application != null, appTag != null, riskRating != null,
                    compliance != null, environment != null, asset != null, publicFacing != null);
        }
        long rowCount = result.values().stream().mapToLong(List::size).sum();
        log.info("operation=dashboard.query event=completed status=SUCCESS reportType={} durationMs={} rowCount={}",
                type.name(), durationMs, rowCount);
        if (durationMs > 2_000) {
            log.warn("operation=dashboard.query event=slow_query status=WARNING reportType={} durationMs={} threshold=2000ms",
                    type.name(), durationMs);
        }
        return result;
    }

    public List<Object[]> aggregateLifecycle(String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        ReportType type = ReportType.valueOf(sectionId);
        String sql = "select f.lifecycle_state, count(f.id) from " + type.name() + "_finding f "
                + "where " + dashboardFilterPredicate(false) + " group by f.lifecycle_state";
        return jdbc.query(sql, dashboardParams(admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing),
                (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
    }

    public List<Object[]> aggregateCurrentActions(String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        ReportType type = ReportType.valueOf(sectionId);
        String actionTable = type.name() + "_remediation_action";
        String sql = "select a.action_type, count(a.id) from " + actionTable + " a "
                + "join " + type.name() + "_finding f on f.id=a.finding_id "
                + "where a.action_type<>'REMEDIATION_DATE' and f.lifecycle_state='OPEN' "
                + "and not exists (select 1 from " + actionTable + " newer "
                + "where newer.finding_id=a.finding_id and newer.action_type<>'REMEDIATION_DATE' "
                + "and (newer.created_at>a.created_at or (newer.created_at=a.created_at and newer.id>a.id))) "
                + dashboardFilterPredicate(true) + " group by a.action_type";
        return jdbc.query(sql, dashboardParams(admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing),
                (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
    }

    public long countCurrentWithoutRemediation(String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        ReportType type = ReportType.valueOf(sectionId);
        String actionTable = type.name() + "_remediation_action";
        String sql = "select count(f.id) from " + type.name() + "_finding f "
                + "where f.lifecycle_state='OPEN' " + dashboardFilterPredicate(true)
                + "and not exists (select 1 from " + actionTable + " a where a.finding_id=f.id and a.action_type<>'REMEDIATION_DATE')";
        Long count = jdbc.queryForObject(sql, dashboardParams(admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing), Long.class);
        return count == null ? 0 : count;
    }

    public Page<FindingRowDto> findLatestAsOf(String sectionId, Instant asOf, boolean admin, Long userId, Pageable pageable) {
        ReportType type = ReportType.valueOf(sectionId);
        String findingTable = type.name() + "_finding";
        String batchTable = "import_" + type.name() + "_batch";
        String changeTable = type.name() + "_finding_change_all";
        String presenceTable = type.name() + "_batch_presence_all";
        String where = "where coalesce(b.completed_at, b.created_at) <= :asOf "
                + "and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId "
                + "and ((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) "
                + "or (s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId))) ";

        String dataSql = "select " + findingProjection(type) + ", p.classification as batch_classification "
                + "from " + findingTable + " f "
                + "join " + batchTable + " b on b.id=f.first_seen_batch_id "
                + "left join " + presenceTable + " p on p.finding_id=f.id and p.batch_id=f.last_seen_batch_id "
                + where + "order by f.updated_at desc, f.id asc limit :limit offset :offset";
        String countSql = "select count(*) from " + findingTable + " f join " + batchTable + " b on b.id=f.first_seen_batch_id " + where;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("asOf", Timestamp.from(asOf))
                .addValue("admin", admin)
                .addValue("userId", userId)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());

        List<FindingRowDto> content = jdbc.query(dataSql, params, (rs, n) -> mapFindingRow(rs));
        if (!content.isEmpty()) {
            List<UUID> findingIds = content.stream().map(FindingRowDto::findingId).toList();
            Map<UUID, Map<String, String>> earlierValues = new HashMap<>();
            String changeSql = "select c.finding_id, c.field_name, c.old_value from " + changeTable + " c "
                    + "join " + batchTable + " cb on cb.id=c.batch_id "
                    + "where c.finding_id in (:ids) and coalesce(cb.completed_at, cb.created_at) > :asOf "
                    + "order by coalesce(cb.completed_at, cb.created_at) asc, cb.id asc";
            jdbc.query(changeSql, new MapSqlParameterSource().addValue("ids", findingIds).addValue("asOf", Timestamp.from(asOf)), rs -> {
                UUID fid = rs.getObject("finding_id", UUID.class);
                String field = rs.getString("field_name");
                String oldVal = textValue(rs.getObject("old_value"));
                earlierValues.computeIfAbsent(fid, ignored -> new HashMap<>()).putIfAbsent(field, oldVal);
            });
            if (!earlierValues.isEmpty()) {
                content = content.stream().map(row -> applyAsOfOverrides(row, earlierValues.get(row.findingId()))).toList();
            }
        }
        Long total = jdbc.queryForObject(countSql, params, Long.class);
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    public Page<Object[]> pivotGroups(String sectionId, boolean admin, Long userId, String ip, String application,
            String appTag, String riskRating, String severity, String compliance, String environment, String query, Pageable pageable) {
        ReportType type = ReportType.valueOf(sectionId);
        String findingTable = type.name() + "_finding";
        String commentTable = type.name() + "_comment";
        boolean appSec = type == ReportType.appsec_findings_pt;
        String tagExpr = appSec ? "f.record_id" : "coalesce(f.app_tag,'')";
        String riskExpr = appSec ? "f.severity" : "f.risk_rating";
        String identityExpr = appSec ? "f.record_id" : "f.uid";

        String where = "where f.lifecycle_state='OPEN' "
                + "and (cast(:ip as varchar) is null or lower(f.ip_address)=lower(cast(:ip as varchar))) "
                + "and (cast(:application as varchar) is null or lower(f.application_name)=lower(cast(:application as varchar))) "
                + "and (cast(:appTag as varchar) is null or lower(" + tagExpr + ")=lower(cast(:appTag as varchar))) "
                + "and (cast(:riskRating as varchar) is null or lower(f.risk_rating)=lower(cast(:riskRating as varchar))) "
                + "and (cast(:severity as varchar) is null or lower(f.severity)=lower(cast(:severity as varchar))) "
                + "and (cast(:compliance as varchar) is null or lower(f.compliance_status)=lower(cast(:compliance as varchar))) "
                + "and (cast(:environment as varchar) is null or lower(f.environment)=lower(cast(:environment as varchar))) "
                + "and (cast(:query as varchar) is null or lower(coalesce(f.display_name,'')) like concat('%',lower(cast(:query as varchar)),'%') "
                + "     or lower(coalesce(" + identityExpr + ",'')) like concat('%',lower(cast(:query as varchar)),'%')) "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId))) ";

        String latestCommentFilter = "where c2.deleted=false and f2.lifecycle_state='OPEN' "
                + "and lower(coalesce(f2.ip_address,''))=lower(g.ip_addr) "
                + "and lower(coalesce(f2.application_name,''))=lower(g.app_name) "
                + "and lower(coalesce(f2.app_tag,''))=lower(g.tag_val) "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(f2.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(f2.application_name)))) "
                + "or (f2.owner_email is not null and lower(trim(f2.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId))) "
                + "order by c2.created_at desc, c2.id desc limit 1";

        String groupedSql = "select coalesce(f.ip_address,'') as ip_addr, coalesce(f.application_name,'') as app_name, " + tagExpr + " as tag_val, "
                + "count(distinct case when lower(" + riskExpr + ")='critical' then f.id end) as crit_cnt, "
                + "count(distinct case when lower(" + riskExpr + ")='high' then f.id end) as high_cnt, "
                + "count(distinct case when lower(" + riskExpr + ")='medium' then f.id end) as med_cnt, "
                + "count(distinct case when lower(" + riskExpr + ")='low' then f.id end) as low_cnt, "
                + "count(distinct f.id) as f_cnt, count(distinct c.id) as c_cnt "
                + "from " + findingTable + " f "
                + "left join " + commentTable + " c on c.finding_id=f.id and c.deleted=false "
                + where
                + "group by coalesce(f.ip_address,''), coalesce(f.application_name,''), " + tagExpr + " "
                + "order by 1,2,3 limit :limit offset :offset";

        String selectSql = "select g.ip_addr, g.app_name, g.tag_val, g.crit_cnt, g.high_cnt, g.med_cnt, g.low_cnt, g.f_cnt, g.c_cnt, "
                + "(select c2.comment_text from " + commentTable + " c2 join " + findingTable + " f2 on f2.id=c2.finding_id " + latestCommentFilter + "), "
                + "(select c2.actor_user_id from " + commentTable + " c2 join " + findingTable + " f2 on f2.id=c2.finding_id " + latestCommentFilter + "), "
                + "(select c2.created_at from " + commentTable + " c2 join " + findingTable + " f2 on f2.id=c2.finding_id " + latestCommentFilter + "), "
                + "(select (c2.created_at < f2.updated_at) from " + commentTable + " c2 join " + findingTable + " f2 on f2.id=c2.finding_id " + latestCommentFilter + ") "
                + "from (" + groupedSql + ") g order by 1,2,3";

        String countSql = "select count(*) from (select coalesce(f.ip_address,'') as ip_addr, coalesce(f.application_name,'') as app_name, " + tagExpr + " as tag_val "
                + "from " + findingTable + " f " + where
                + "group by coalesce(f.ip_address,''), coalesce(f.application_name,''), " + tagExpr + ") grouped_rows";

        MapSqlParameterSource params = filterParams(admin, userId, ip, application, appTag, riskRating, severity, compliance, environment, query)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());

        List<Object[]> content = jdbc.query(selectSql, params, (rs, n) -> new Object[]{
                rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getLong(7),
                rs.getLong(8), rs.getLong(9),
                rs.getObject(10), rs.getString(11), rs.getObject(12), rs.getObject(13)
        });
        Long total = jdbc.queryForObject(countSql, params, Long.class);
        return new PageImpl<>(content, pageable, total == null ? 0 : total);
    }

    public Page<Object[]> commentIpGroups(String sectionId, boolean admin, Long userId, Pageable pageable) {
        ReportType type = ReportType.valueOf(sectionId);
        String findingTable = type.name() + "_finding";
        String where = "where f.lifecycle_state='OPEN' and f.ip_address is not null and trim(f.ip_address)<>'' "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId))) ";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("admin", admin)
                .addValue("userId", userId)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        List<Object[]> rows = jdbc.query(
                "select f.ip_address, count(distinct f.id) from " + findingTable + " f " + where
                        + "group by f.ip_address order by lower(f.ip_address), f.ip_address limit :limit offset :offset",
                params, (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
        Long total = jdbc.queryForObject(
                "select count(*) from (select f.ip_address from " + findingTable + " f " + where + "group by f.ip_address) visible_ips",
                params, Long.class);
        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    public long[] commentIpSummary(String sectionId, boolean admin, Long userId) {
        ReportType type = ReportType.valueOf(sectionId);
        String sql = "select count(distinct f.ip_address), count(*) from " + type.name() + "_finding f "
                + "where f.lifecycle_state='OPEN' and f.ip_address is not null and trim(f.ip_address)<>'' "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId)))";
        Long[] counts = jdbc.queryForObject(sql,
                new MapSqlParameterSource("admin", admin).addValue("userId", userId),
                (rs, row) -> new Long[]{rs.getLong(1), rs.getLong(2)});
        return counts == null ? new long[]{0, 0} : new long[]{counts[0], counts[1]};
    }

    public Page<Object[]> commentApplicationGroups(String sectionId, String ipAddress, boolean admin, Long userId, Pageable pageable) {
        ReportType type = ReportType.valueOf(sectionId);
        String findingTable = type.name() + "_finding";
        String where = "where f.lifecycle_state='OPEN' and f.ip_address is not null and f.application_name is not null "
                + "and lower(f.ip_address)=lower(cast(:ipAddress as varchar)) "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId))) ";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ipAddress", ipAddress)
                .addValue("admin", admin)
                .addValue("userId", userId)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        List<Object[]> rows = jdbc.query(
                "select f.application_name, count(distinct f.id) from " + findingTable + " f " + where
                        + "group by f.application_name order by lower(f.application_name), f.application_name limit :limit offset :offset",
                params, (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
        Long total = jdbc.queryForObject(
                "select count(*) from (select f.application_name from " + findingTable + " f " + where + "group by f.application_name) visible_applications",
                params, Long.class);
        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    private FindingRowDto mapFindingRow(ResultSet rs) throws SQLException {
        String rawSourceValues = textValue(rs.getObject("source_values"));
        Map<String, String> sourceMap = parseSourceValues(rawSourceValues);
        Timestamp updatedAt = rs.getTimestamp("updated_at");
        Instant observedAt = updatedAt == null ? null : updatedAt.toInstant();
        String classification = rs.getString("batch_classification");
        if (classification == null) classification = "CURRENT";
        return new FindingRowDto(
                rs.getObject("id", UUID.class),
                rs.getString("resolved_identity"),
                rs.getObject("last_seen_batch_id", UUID.class),
                null,
                classification,
                rs.getString("lifecycle_state"),
                observedAt,
                rs.getString("finding_type"),
                rs.getString("port"),
                rs.getString("risk_score"),
                rs.getString("risk_rating"),
                rs.getString("compliance_status"),
                rs.getString("severity"),
                textValue(rs.getObject("results")),
                textValue(rs.getObject("targets")),
                rs.getString("display_name"),
                rs.getString("app_tag"),
                rs.getString("ip_address"),
                rs.getString("application_name"),
                rs.getString("environment"),
                rs.getString("owned_by"),
                rs.getString("application_id"),
                rs.getString("owner_email"),
                rs.getString("cm4"),
                rs.getString("cm5"),
                rs.getString("cm6"),
                rs.getString("plan_application_owner_1"),
                rs.getString("plan_application_owner_2"),
                null,
                null,
                null,
                null,
                null,
                sourceMap,
                rs.getString("asset"),
                rs.getString("public_facing_application")
        );
    }

    private FindingRowDto applyAsOfOverrides(FindingRowDto row, Map<String, String> overrides) {
        if (overrides == null || overrides.isEmpty()) return row;
        Map<String, String> src = overrides.containsKey("source_values")
                ? parseSourceValues(overrides.get("source_values"))
                : row.sourceValues();
        return new FindingRowDto(
                row.findingId(), row.sourceUid(), row.importBatchId(), row.sourceRowNumber(),
                row.classification(), row.lifecycleState(), row.observedAt(),
                overrides.getOrDefault("finding_type", row.type()),
                overrides.getOrDefault("port", row.port()),
                overrides.getOrDefault("risk_score", row.riskScore()),
                overrides.getOrDefault("risk_rating", row.riskRating()),
                overrides.getOrDefault("compliance_status", row.complianceStatus()),
                overrides.getOrDefault("severity", row.severity()),
                overrides.getOrDefault("results", row.results()),
                overrides.getOrDefault("targets", row.targets()),
                overrides.getOrDefault("display_name", row.displayName()),
                overrides.getOrDefault("app_tag", row.appTag()),
                overrides.getOrDefault("ip_address", row.ipAddress()),
                overrides.getOrDefault("application_name", row.applicationName()),
                overrides.getOrDefault("environment", row.environment()),
                overrides.getOrDefault("owned_by", row.ownedBy()),
                overrides.getOrDefault("application_id", row.applicationId()),
                overrides.getOrDefault("owner_email", row.ownerEmail()),
                overrides.getOrDefault("cm4", row.cm4()),
                overrides.getOrDefault("cm5", row.cm5()),
                overrides.getOrDefault("cm6", row.cm6()),
                overrides.getOrDefault("plan_application_owner_1", row.planApplicationOwner1()),
                overrides.getOrDefault("plan_application_owner_2", row.planApplicationOwner2()),
                row.remediationAction(), row.remediationDate(),
                row.latestCommentText(), row.latestCommentActorDisplayName(), row.latestCommentCreatedAt(),
                src,
                overrides.getOrDefault("asset", row.asset()),
                overrides.getOrDefault("public_facing_application", row.publicFacingApplication())
        );
    }

    private Map<String, String> parseSourceValues(String raw) {
        if (raw == null || raw.isBlank()) return Map.of();
        try {
            return json.readValue(raw, json.getTypeFactory().constructMapType(Map.class, String.class, String.class));
        } catch (Exception ignored) {
            return Map.of();
        }
    }

    private static String textValue(Object value) {
        if (value == null) return null;
        if (value instanceof Clob clob) {
            try { return clob.getSubString(1, Math.toIntExact(clob.length())); }
            catch (SQLException | ArithmeticException e) { throw new IllegalStateException("Could not read text value", e); }
        }
        return Objects.toString(value);
    }

    private static String dashboardFilterPredicate(boolean withPrefixAnd) {
        return (withPrefixAnd ? "and " : "")
                + "(cast(:application as varchar) is null or lower(f.application_name)=lower(cast(:application as varchar))) "
                + "and (cast(:appTag as varchar) is null or lower(f.app_tag)=lower(cast(:appTag as varchar))) "
                + "and (cast(:riskRating as varchar) is null or lower(f.risk_rating)=lower(cast(:riskRating as varchar))) "
                + "and ((:complianceUnspecified=true and (f.compliance_status is null or trim(f.compliance_status)='')) "
                + "or (:complianceUnspecified=false and (cast(:compliance as varchar) is null or lower(f.compliance_status)=lower(cast(:compliance as varchar))))) "
                + "and (cast(:environment as varchar) is null or lower(f.environment)=lower(cast(:environment as varchar))) "
                + "and (cast(:asset as varchar) is null or lower(f.asset)=lower(cast(:asset as varchar))) "
                + "and (cast(:publicFacing as varchar) is null or lower(f.public_facing_application)=lower(cast(:publicFacing as varchar))) "
                + "and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId "
                + "and ((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) "
                + "or (s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) "
                + "or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=:userId))) ";
    }

    private static MapSqlParameterSource dashboardParams(boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        boolean complianceUnspecified = "__UNSPECIFIED__".equals(compliance);
        return new MapSqlParameterSource()
                .addValue("admin", admin)
                .addValue("userId", userId)
                .addValue("application", application)
                .addValue("appTag", appTag)
                .addValue("riskRating", riskRating)
                .addValue("compliance", complianceUnspecified ? null : compliance)
                .addValue("complianceUnspecified", complianceUnspecified)
                .addValue("environment", environment)
                .addValue("asset", asset)
                .addValue("publicFacing", publicFacing);
    }

    private static MapSqlParameterSource filterParams(boolean admin, Long userId,
            String ip, String application, String appTag, String riskRating, String severity,
            String compliance, String environment, String query) {
        return new MapSqlParameterSource()
                .addValue("admin", admin)
                .addValue("userId", userId)
                .addValue("ip", ip)
                .addValue("application", application)
                .addValue("appTag", appTag)
                .addValue("riskRating", riskRating)
                .addValue("severity", severity)
                .addValue("compliance", compliance)
                .addValue("environment", environment)
                .addValue("query", query);
    }
}

