package com.company.vapt.finding.repository;

import com.company.vapt.user.service.FindingScope;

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

    private final io.micrometer.core.instrument.MeterRegistry metrics;

    public FindingReadRepository(NamedParameterJdbcTemplate jdbc, io.micrometer.core.instrument.MeterRegistry metrics) {
        this.metrics = metrics;
        this.jdbc = jdbc;
    }

    public Map<String, List<String>> filterOptions(String sectionId, boolean admin, Long userId) {
        ReportType type = ReportType.valueOf(sectionId);
        String table = type.name() + "_finding";
        String scope = " and (:admin=true or " + FindingScope.predicate("f",":userId",":userId") + ")";
        MapSqlParameterSource params = new MapSqlParameterSource("admin", admin).addValue("userId", userId);
        Map<String, List<String>> result = new LinkedHashMap<>();
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("applications", "f.application_name");
        columns.put("appTags", type == ReportType.appsec_findings_pt ? "f.record_id" : "f.app_tag");
        columns.put("riskRatings", type == ReportType.appsec_findings_pt ? "f.severity" : "f.risk_rating");
        columns.put("complianceStatuses", "f.compliance_status");
        columns.keySet().forEach(key->result.put(key,new ArrayList<>()));
        String metric=columns.entrySet().stream().map(e->"when grouping("+e.getValue()+")=0 then '"+e.getKey()+"'")
                .collect(java.util.stream.Collectors.joining(" ","case "," end"));
        String value=String.join(",",columns.values());
        String sql="select "+metric+" as kind,coalesce("+value+") as label from "+table+
                " f where f.lifecycle_state='OPEN' "+scope+" group by grouping sets ("+value+") order by label";
        String buckets=type.name()+"_filter_buckets";
        if (available(buckets)) {
            sql = "with visible as materialized (select * from "+buckets+" f where true "+scope+") "
                    +"select 'applications',application_name as label from visible "
                    +"union select 'appTags',unnest(tags) from visible "
                    +"union select 'riskRatings',unnest(risks) from visible "
                    +"union select 'complianceStatuses',unnest(compliances) from visible order by 2";
        }
        jdbc.query(sql,params,(org.springframework.jdbc.core.RowCallbackHandler) rs->{
            String label=rs.getString(2);
            if(label!=null && !label.isBlank()) result.get(rs.getString(1)).add(label);
        });
        return result;
    }

    private static String dataWhere(ReportType type) {
        String identityExpr = type == ReportType.appsec_findings_pt ? "f.record_id" : "f.uid";
        String tagExpr = type == ReportType.appsec_findings_pt ? "f.record_id" : "f.app_tag";
        return "where f.lifecycle_state='OPEN' "
                + "and (cast(:ip as varchar) is null or lower(f.ip_address)=lower(cast(:ip as varchar)) or lower(f.targets)=lower(cast(:ip as varchar))) "
                + "and (cast(:application as varchar) is null or lower(f.application_name)=lower(cast(:application as varchar))) "
                + "and (cast(:appTag as varchar) is null or lower(" + tagExpr + ")=lower(cast(:appTag as varchar))) "
                + "and (cast(:riskRating as varchar) is null or lower(f.risk_rating)=lower(cast(:riskRating as varchar))) "
                + "and (cast(:severity as varchar) is null or lower(f.severity)=lower(cast(:severity as varchar))) "
                + "and (cast(:compliance as varchar) is null or lower(f.compliance_status)=lower(cast(:compliance as varchar))) "
                + "and (cast(:environment as varchar) is null or lower(f.environment)=lower(cast(:environment as varchar))) "
                + "and (cast(:query as varchar) is null or strpos(lower(f.ip_address),lower(cast(:query as varchar)))>0 or strpos(lower(f.targets),lower(cast(:query as varchar)))>0 or strpos(lower(f.application_name),lower(cast(:query as varchar)))>0 or lower(coalesce(f.display_name,'')) like concat('%',lower(cast(:query as varchar)),'%') "
                + "or lower(coalesce(f.source_values,'')) like concat('%',lower(cast(:query as varchar)),'%') "
                + "or lower(coalesce(" + identityExpr + ",'')) like concat('%',lower(cast(:query as varchar)),'%')) "
                + "and (:admin=true or " + FindingScope.predicate("f",":userId",":userId") + ") ";
    }

    public record Selection(List<UUID> ids, UUID revision) {}

    public Selection selection(ReportType type,boolean admin,Long user,String ip,String application,String tag,String risk,
            String severity,String compliance,String environment,String query,boolean lock) {
        var p=filterParams(admin,user,trim(ip),trim(application),trim(tag),trim(risk),trim(severity),trim(compliance),trim(environment),trim(query));
        String sql="select f.id,f.last_seen_batch_id,(select id from "+type.name()+
                "_remediation_action where finding_id=f.id order by created_at desc,id desc limit 1) as action_id from "+
                type.name()+"_finding f "+dataWhere(type)+" order by f.id"+(lock?" for update of f":"");
        StringBuilder stamp=new StringBuilder();
        List<UUID> ids=jdbc.query(sql,p,(rs,n)->{
            stamp.append(rs.getString(1)).append('/').append(rs.getString(2)).append('/').append(rs.getString(3)).append(';');
            return rs.getObject(1,UUID.class);
        });
        return new Selection(ids, UUID.nameUUIDFromBytes(stamp.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static String orderBy(String sort, String direction) {
        return "order by "+SORT_COLUMNS.getOrDefault(sort,"f.updated_at")+("asc".equalsIgnoreCase(direction)?" asc":" desc")+", f.id asc";
    }

    /** A single PostgreSQL cursor under the caller's repeatable-read transaction. */
    public java.util.stream.Stream<FindingRowDto> exportRows(ReportType t,boolean admin,Long userId,
            com.company.vapt.finding.service.ReportExportService.Filters f) {
        var reader=new org.springframework.jdbc.core.JdbcTemplate(Objects.requireNonNull(jdbc.getJdbcTemplate().getDataSource()));
        reader.setFetchSize(1000);
        var params=filterParams(admin,userId,trim(f.ipAddress()),trim(f.application()),trim(f.appTag()),
                trim(f.riskRating()),trim(f.severity()),trim(f.compliance()),trim(f.environment()),trim(f.query()));
        String order=orderBy("sourceRowNumber".equals(f.sort())?"sourceRecord.sourceRowNumber":Objects.toString(f.sort(),"observedAt"),f.direction());
        String sql="select "+findingProjection(t)+", null as batch_classification, "+WORKFLOW_FIELDS
                +"from "+t.name()+"_finding f "+workflowJoins(t)+dataWhere(t)+order;
        return new NamedParameterJdbcTemplate(reader).queryForStream(sql,params,(rs,n)->mapFindingRow(rs,true));
    }

    private static final String WORKFLOW_FIELDS = "case when a.action_type='ALREADY_REMEDIATED' then 'REMEDIATED' else a.action_type end as current_action,"+
                "d.selected_date,c.comment_text,coalesce(u.full_name,u.email,c.actor_user_id) as author,c.created_at as commented ";

    private static String workflowJoins(ReportType t) {
        return "left join lateral (select action_type from "+t.name()+
                "_remediation_action where finding_id=f.id and action_type<>'REMEDIATION_DATE' order by created_at desc,id desc limit 1) a on true "+
                "left join lateral (select selected_date from "+t.name()+
                "_remediation_action where finding_id=f.id and action_type='REMEDIATION_DATE' order by created_at desc,id desc limit 1) d on true "+
                "left join lateral (select actor_user_id,comment_text,created_at from "+t.name()+
                "_comment where finding_id=f.id and not deleted order by created_at desc,id desc limit 1) c on true "+
                "left join app_user u on u.id::text=c.actor_user_id ";
    }

    private static String trim(String value) { return value==null || value.isBlank()?null:value.trim(); }

    public Page<FindingRowDto> findCurrentPage(String sectionId, boolean admin, Long userId,
            String ip, String application, String appTag, String riskRating, String compliance,
            String environment, String query, String severity, String sortBy, String direction, Pageable pageable) {
        ReportType type = ReportType.valueOf(sectionId);
        String findingTable = type.name() + "_finding";
        String presenceTable = type.name() + "_batch_presence_all";
        boolean unfiltered = java.util.stream.Stream.of(ip,application,appTag,riskRating,severity,compliance,environment,query)
                .allMatch(Objects::isNull);
        // Avoid generic plans with eight optional predicates on routine page reads.
        String where = unfiltered ? "where f.lifecycle_state='OPEN' " +
                (admin ? "" : "and (" + FindingScope.predicate("f",":userId",":userId") + ") ") : dataWhere(type);
        String orderBy = orderBy(sortBy,direction);

        // Page narrow keys first. A history join on the full working set spills on large reports.
        String dataSql = "with page as materialized (select f.id from " + findingTable + " f "
                + where + orderBy + " limit :limit offset :offset) select " + findingProjection(type)
                + ", p.classification as batch_classification, " + WORKFLOW_FIELDS + "from page join " + findingTable + " f on f.id=page.id "
                + "left join lateral (select bp.classification from " + presenceTable
                + " bp where bp.finding_id=f.id and bp.batch_id=f.last_seen_batch_id limit 1) p on true "
                + workflowJoins(type) + orderBy;
        String countSql = unfiltered
                ? "select coalesce(sum(f.n),0) from " + lifecycleSource(type) + "where f.lifecycle_state='OPEN' and (:admin or "
                    + FindingScope.predicate("f",":userId",":userId") + ")"
                : "select count(*) from " + findingTable + " f " + where;

        MapSqlParameterSource params = filterParams(admin, userId, ip, application, appTag, riskRating, severity, compliance, environment, query)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());

        List<FindingRowDto> content = metrics.timer("data.search.page", "section", sectionId)
                .record(() -> jdbc.query(dataSql, params, (rs, rowNum) -> mapFindingRow(rs,true)));
        Long total = content.size()<pageable.getPageSize() && (!content.isEmpty() || pageable.getOffset()==0)
                ? pageable.getOffset()+content.size() : metrics.timer("data.search.count", "section", sectionId)
                        .record(() -> jdbc.queryForObject(countSql, params, Long.class));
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

    // A probe and its subsequent read must see the same version during publication.
    private boolean available(String table) {
        Integer isolation=org.springframework.transaction.support.TransactionSynchronizationManager
                .getCurrentTransactionIsolationLevel();
        return isolation!=null && isolation>=java.sql.Connection.TRANSACTION_REPEATABLE_READ
                && Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from "+table+")",Map.of(),Boolean.class));
    }

    private String lifecycleSource(ReportType type) {
        String coverage=type.name()+"_coverage_totals";
        return available(coverage)
                ? "(select lifecycle_state,ip_address,application_name,owner_email,cm5,cm6,weight as n from "+coverage+") f "
                : totals(type,null);
    }

    private String totals(ReportType type,String appTag) {
        // Data and dashboard reads share a repeatable snapshot. Choose one source up front:
        // planning the UNION fallback otherwise starts parallel workers even on a hit.
        if(appTag==null) {
            Integer isolation=org.springframework.transaction.support.TransactionSynchronizationManager
                    .getCurrentTransactionIsolationLevel();
            if(isolation==null || isolation<java.sql.Connection.TRANSACTION_REPEATABLE_READ)
                return type.name()+"_counts f ";
            String table=type.name()+"_finding_totals";
            if(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from "+table+")", Map.of(),Boolean.class)))
                return table+" f ";
        }
        return "(select *,1::bigint as n from "+type.name()+"_axes) f ";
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
                + "sum(f.n) as finding_count from " + totals(type,appTag)
                + "where f.lifecycle_state='OPEN' and " + dashboardFilterPredicate(false)
                + "group by grouping sets (" + groupingSets + ") ";
        String summary=type.name()+"_summary_buckets";
        if(admin && java.util.stream.Stream.of(application,appTag,riskRating,compliance,environment,asset,publicFacing)
                .allMatch(Objects::isNull) && available(summary)) {
            sql="select metric,dimension_value,finding_count from "+summary;
        }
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
        if(java.util.stream.Stream.of(application,appTag,riskRating,compliance,environment,asset,publicFacing)
                .allMatch(Objects::isNull)) {
            String counts="select f.lifecycle_state,sum(f.n) from "+lifecycleSource(type)
                    +"where f.lifecycle_state<>'WITHDRAWN' and (:admin or "
                    +FindingScope.predicate("f",":userId",":userId")+") group by f.lifecycle_state";
            return jdbc.query(counts,new MapSqlParameterSource("admin",admin).addValue("userId",userId),
                    (rs,n)->new Object[]{rs.getString(1),rs.getLong(2)});
        }
        String source=totals(type,appTag);
        String sql = "select f.lifecycle_state, sum(f.n) from " + source
                + "where f.lifecycle_state<>'WITHDRAWN' and " + dashboardFilterPredicate(false) + " group by f.lifecycle_state";
        return jdbc.query(sql, dashboardParams(admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing),
                (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
    }

    public List<Object[]> aggregateCurrentActions(String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        ReportType type = ReportType.valueOf(sectionId);
        String actionTable = type.name() + "_remediation_action";
        // The chart counts one response per currently open finding, including promised dates.
        String sql = """
                with latest as (
                    select distinct on (finding_id) finding_id, action_type, created_at
                    from %1$s order by finding_id, created_at desc, id desc
                )
                select case when a.action_type='ALREADY_REMEDIATED' then 'REMEDIATED' else a.action_type end, count(*)
                from latest a join %2$s_finding f on f.id=a.finding_id
                where f.lifecycle_state='OPEN' and not exists (
                    select 1 from %2$s_reconciliation_all e
                    join import_%2$s_batch b on b.id=e.batch_id and b.status='COMMITTED'
                    where e.finding_id=f.id and e.event_type='REOPENED' and e.occurred_at>a.created_at
                )
                """.formatted(actionTable,type.name()) + dashboardFilterPredicate(true) + " group by 1";
        return jdbc.query(sql, dashboardParams(admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing),
                (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
    }

    public Page<FindingRowDto> findLatestAsOf(String sectionId, Instant asOf, boolean admin, Long userId, Pageable pageable) {
        ReportType type = ReportType.valueOf(sectionId);
        String findingTable = type.name() + "_finding";
        String batchTable = "import_" + type.name() + "_batch";
        String changeTable = type.name() + "_finding_change_all";
        String presenceTable = type.name() + "_batch_presence_all";
        String where = "where b.status='COMMITTED' and coalesce(b.completed_at, b.created_at) <= :asOf "
                + "and (:admin=true or " + FindingScope.predicate("f",":userId",":userId") + ") ";

        // Keep authorization on today's assignments. Reconstruct the observation metadata at the same
        // publication cutoff as its fields, without loading presence history for every matching row.
        String projection = findingProjection(type)
                .replace("f.last_seen_batch_id", "coalesce(p.batch_id,f.first_seen_batch_id) as last_seen_batch_id")
                .replace("f.updated_at", "coalesce(p.observed,b.completed_at,b.created_at) as updated_at");
        String dataSql = "with page as materialized (select f.id from " + findingTable + " f "
                + "join " + batchTable + " b on b.id=f.first_seen_batch_id "
                + where + "order by f.id limit :limit offset :offset) select " + projection
                + ", p.classification as batch_classification from page join " + findingTable + " f on f.id=page.id "
                + "join " + batchTable + " b on b.id=f.first_seen_batch_id "
                + "left join lateral (select h.batch_id,h.classification,coalesce(c.completed_at,c.created_at) as observed "
                + "from " + presenceTable + " h join " + batchTable + " c on c.id=h.batch_id "
                + "where h.finding_id=f.id and c.status='COMMITTED' and coalesce(c.completed_at,c.created_at)<=:asOf "
                + "order by observed desc,c.id desc limit 1) p on true order by f.id";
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
            String changeSql = "select c.finding_id, c.field_name, c.old_value,coalesce(cb.completed_at,cb.created_at) changed_at from " + changeTable + " c "
                    + "join " + batchTable + " cb on cb.id=c.batch_id "
                    + "where cb.status='COMMITTED' and c.finding_id in (:ids) and coalesce(cb.completed_at, cb.created_at) > :asOf "
                    + "union all select finding_id,field_name,old_value,changed_at from cmdb_mapping_change "
                    + "where section='"+type.name()+"' and finding_id in (:ids) and changed_at>:asOf order by changed_at";
            jdbc.query(changeSql, new MapSqlParameterSource().addValue("ids", findingIds).addValue("asOf", Timestamp.from(asOf)), rs -> {
                UUID fid = rs.getObject("finding_id", UUID.class);
                String field = rs.getString("field_name");
                String oldVal = textValue(rs.getObject("old_value"));
                Map<String,String> prior=earlierValues.computeIfAbsent(fid, ignored -> new HashMap<>());
                if (!prior.containsKey(field)) prior.put(field,oldVal);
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
                + "and (:admin=true or " + FindingScope.predicate("f",":userId",":userId") + ") ";

        String latestCommentFilter = "where c2.deleted=false and f2.lifecycle_state='OPEN' "
                + "and lower(coalesce(f2.ip_address,''))=lower(g.ip_addr) "
                + "and lower(coalesce(f2.application_name,''))=lower(g.app_name) "
                + "and lower(coalesce(f2.app_tag,''))=lower(g.tag_val) "
                + "and (:admin=true or " + FindingScope.predicate("f2",":userId",":userId") + ") "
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
        String findingTable = type.name() + "_visible_ips";
        String where = "where (:admin=true or " + FindingScope.predicate("f",":userId",":userId") + ") ";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("admin", admin)
                .addValue("userId", userId)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        List<Object[]> rows = jdbc.query(
                "select f.ip_address, sum(f.n) from " + findingTable + " f " + where
                        + "group by f.ip_address order by lower(f.ip_address), f.ip_address limit :limit offset :offset",
                params, (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
        Long total = jdbc.queryForObject(
                "select count(*) from (select f.ip_address from " + findingTable + " f " + where + "group by f.ip_address) visible_ips",
                params, Long.class);
        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    public long[] commentIpSummary(String sectionId, boolean admin, Long userId) {
        ReportType type = ReportType.valueOf(sectionId);
        String sql = "select count(distinct f.ip_address), coalesce(sum(f.n),0) from " + type.name() + "_visible_ips f "
                + "where (:admin=true or " + FindingScope.predicate("f",":userId",":userId") + ")";
        Long[] counts = jdbc.queryForObject(sql,
                new MapSqlParameterSource("admin", admin).addValue("userId", userId),
                (rs, row) -> new Long[]{rs.getLong(1), rs.getLong(2)});
        return counts == null ? new long[]{0, 0} : new long[]{counts[0], counts[1]};
    }

    public Page<Object[]> commentApplicationGroups(String sectionId, String ipAddress, boolean admin, Long userId, Pageable pageable) {
        ReportType type = ReportType.valueOf(sectionId);
        String findingTable = type.name() + "_counts";
        String where = "where f.lifecycle_state='OPEN' and f.ip_address is not null and f.application_name is not null "
                + "and lower(f.ip_address)=lower(cast(:ipAddress as varchar)) "
                + "and (:admin=true or " + FindingScope.predicate("f",":userId",":userId") + ") ";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ipAddress", ipAddress)
                .addValue("admin", admin)
                .addValue("userId", userId)
                .addValue("limit", pageable.getPageSize())
                .addValue("offset", pageable.getOffset());
        List<Object[]> rows = jdbc.query(
                "select f.application_name, sum(f.n) from " + findingTable + " f " + where
                        + "group by f.application_name order by lower(f.application_name), f.application_name limit :limit offset :offset",
                params, (rs, n) -> new Object[]{rs.getString(1), rs.getLong(2)});
        Long total = jdbc.queryForObject(
                "select count(*) from (select f.application_name from " + findingTable + " f " + where + "group by f.application_name) visible_applications",
                params, Long.class);
        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    private FindingRowDto mapFindingRow(ResultSet rs) throws SQLException { return mapFindingRow(rs,false); }

    private FindingRowDto mapFindingRow(ResultSet rs,boolean includeWorkflow) throws SQLException {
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
                includeWorkflow ? rs.getString("current_action") : null,
                includeWorkflow ? rs.getObject("selected_date",LocalDate.class) : null,
                includeWorkflow ? rs.getString("comment_text") : null,
                includeWorkflow ? rs.getString("author") : null,
                includeWorkflow && rs.getTimestamp("commented")!=null ? rs.getTimestamp("commented").toInstant() : null,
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

    public record DateCoverage(String email, String owner, String application, long applicable, long pending,
                               long overdue, long pendingApproval, long critical, long high, long medium, long low,
                               long open, long stale, long outstandingRca, Instant lastResponse) {}

    /** Preserve finding multiplicity in totals and individual rows in drill-down. An unfinished RCA survives closure and a later reopening. */
    private static String coverageRows(ReportType type, boolean grouped, String model) {
        String filter=dashboardFilterPredicate(false);
        String live=model==null?filter:"not exists(select 1 from "+model+") and "+filter;
        // Apply scope before aggregation. Keep individual IDs only for the drill-down.
        String keys=grouped?"count(*) as weight":"f.id, f."+type.getIdentityColumn()+" as identity_key, 1 as weight";
        String group=grouped?"""
                group by f.owner_email,f.owned_by,f.primary_owner,f.application_name,f.risk_rating,f.severity,
                         f.lifecycle_state,a.responded,a.promised,r.tasks,a.action_type
                """:"";
        return """
            with reopens as (
                select e.finding_id, max(e.occurred_at) reopened_at,
                       count(*) filter (where approved.id is null) tasks
                from %1$s_reconciliation e
                join import_%1$s_batch b on b.id=e.batch_id and b.status='COMMITTED'
                left join %1$s_rca approved on approved.reopen_event_id=e.id and approved.status='APPROVED'
                where e.event_type='REOPENED' group by e.finding_id
            ), actions as (
                select a.finding_id,
                       nullif((array_agg(a.action_type order by a.created_at desc,a.id desc))[1],'REMEDIATION_DATE') as action_type,
                       (array_agg(a.selected_date order by a.created_at desc,a.id desc))[1] as promised,
                       max(a.created_at) filter(where a.action_type in
                           ('REMEDIATION_DATE','FALSE_POSITIVE_RAISED','ALREADY_REMEDIATED')) as responded
                from %1$s_remediation_action a left join reopens r on r.finding_id=a.finding_id
                where r.reopened_at is null or a.created_at>=r.reopened_at group by a.finding_id
            ), scoped as (
                %5$s
                select %2$s, f.owner_email,f.owned_by,f.primary_owner,f.application_name,f.risk_rating,f.severity,
                       f.lifecycle_state,a.responded,a.promised,r.tasks,a.action_type
                from %1$s_finding f left join reopens r on r.finding_id=f.id
                left join actions a on a.finding_id=f.id
                where (f.lifecycle_state='OPEN' or (f.lifecycle_state='CLOSED' and r.tasks>0)) and %3$s
                %4$s
            ), coverage as (
                select f.*,
                       case when position('@' in f.owner_email)>1 then lower(trim(f.owner_email)) end as email,
                       coalesce(nullif(trim(f.owned_by),''),nullif(trim(f.primary_owner),'')) as owner,
                       coalesce(nullif(trim(f.application_name),''),'Unmapped') as application,
                       lower(coalesce(nullif(trim(f.risk_rating),''),trim(f.severity),'')) as risk,
                       f.lifecycle_state='OPEN' as is_open, coalesce(f.tasks,0) as task_count,
                       f.lifecycle_state='OPEN' and f.action_type is null as eligible,
                       f.lifecycle_state='OPEN' and f.action_type is null and f.promised is null as pending,
                       f.lifecycle_state='OPEN' and f.promised<:today as overdue,
                       f.lifecycle_state='OPEN' and f.action_type='FALSE_POSITIVE_RAISED' as approval,
                       f.lifecycle_state='OPEN' and (f.responded is null or f.responded<current_timestamp-interval '7 days') as stale
                from scoped f
            )
            """.formatted(type.name(),keys,live,
                group,model==null?"":publishedCoverage(type,model));
    }

    // The rollup counts every open finding as pending. Replace just the rows with
    // actions or reopen events, including closed findings with outstanding RCA.
    private static String publishedCoverage(ReportType type,String model) {
        return """
            select weight,owner_email,owned_by,primary_owner,application_name,risk_rating,severity,lifecycle_state,
                   null::timestamptz as responded,null::date as promised,null::bigint as tasks,null::text as action_type
            from %2$s f where f.lifecycle_state='OPEN' and %3$s
            union all
            select delta.weight,f.owner_email,f.owned_by,f.primary_owner,f.application_name,f.risk_rating,f.severity,
                   f.lifecycle_state,delta.responded,delta.promised,delta.tasks,delta.action_type
            from (select finding_id from actions union select finding_id from reopens) changed
            join %1$s_finding f on f.id=changed.finding_id
            left join actions a on a.finding_id=f.id
            left join reopens r on r.finding_id=f.id
            cross join lateral (values
                (1,a.responded,a.promised,r.tasks,a.action_type),
                (-1,null,null,null,null)
            ) delta(weight,responded,promised,tasks,action_type)
            where exists(select 1 from %2$s) and %3$s
              and (f.lifecycle_state='OPEN' or (f.lifecycle_state='CLOSED' and r.tasks>0 and delta.weight=1))
            union all
            """.formatted(type.name(),model,model.endsWith("_overview_totals")?"true":dashboardFilterPredicate(false));
    }

    public List<DateCoverage> coverage(String section,boolean admin,Long userId,String application,String tag,
            String risk,String compliance,String environment,String asset,String publicFacing) {
        var parameters=dashboardParams(admin,userId,application,tag,risk,compliance,environment,asset,publicFacing)
                .addValue("today",com.company.vapt.common.time.TimezoneUtils.currentDate());
        boolean global=admin && application==null && tag==null && risk==null && compliance==null
                && environment==null && asset==null && publicFacing==null;
        ReportType type=ReportType.valueOf(section);
        String model=tag!=null?null:type.name()+(global?"_overview_totals":"_coverage_totals");
        String sql=coverageRows(type,true,model) + """
            select email, coalesce(min(owner),email,'Unmapped'), application,
              sum(weight) filter(where eligible), coalesce(sum(weight) filter(where pending),0), sum(weight) filter(where overdue),
              sum(weight) filter(where approval),
              sum(weight) filter(where pending and risk='critical'),sum(weight) filter(where pending and risk='high'),
              sum(weight) filter(where pending and risk='medium'),sum(weight) filter(where pending and risk='low'),
              sum(weight) filter(where is_open),sum(weight) filter(where stale),sum(task_count*weight),max(responded) filter(where is_open)
            from coverage group by email, application, case when email is null then owner end
            order by 5 desc,2,3
            """;
        return jdbc.query(sql,parameters,(rs,n)->new DateCoverage(rs.getString(1),rs.getString(2),rs.getString(3),
                rs.getLong(4),rs.getLong(5),rs.getLong(6),rs.getLong(7),rs.getLong(8),rs.getLong(9),rs.getLong(10),
                rs.getLong(11),rs.getLong(12),rs.getLong(13),rs.getLong(14),
                rs.getTimestamp(15)==null ? null : rs.getTimestamp(15).toInstant()));
    }

    public record CoverageQuery(String application, String appTag, String riskRating, String compliance,
                                String environment, String asset, String publicFacing) {}
    public record CoverageFinding(String identityKey, String risk, LocalDate promised, Instant responded, long tasks) {}

    public List<CoverageFinding> coverageFindings(ReportType type, boolean admin, Long userId, CoverageQuery q,
            String email, String owner, String app, String metric, int page) {
        String predicate = switch (metric) {
            case "pending" -> "pending";
            case "overdue" -> "overdue";
            case "pendingApproval" -> "approval";
            case "stale" -> "stale";
            case "outstandingRca" -> "task_count>0";
            case "open" -> "is_open";
            default -> throw new com.company.vapt.common.exception.ValidationException("Unknown coverage metric");
        };
        var parameters = dashboardParams(admin,userId,q.application(),q.appTag(),q.riskRating(),q.compliance(),
                q.environment(),q.asset(),q.publicFacing())
                .addValue("today",com.company.vapt.common.time.TimezoneUtils.currentDate())
                .addValue("email",email).addValue("owner",owner).addValue("app",app)
                .addValue("offset",Math.max(0L,25L*page));
        String sql = coverageRows(type,false,null) + """
            select identity_key,risk,promised,responded,task_count from coverage
            where email is not distinct from cast(:email as varchar)
              and (email is not null or coalesce(owner,'Unmapped')=:owner) and application=:app and
            """ + predicate + " order by identity_key,id limit 26 offset :offset";
        return jdbc.query(sql,parameters,(rs,n)->new CoverageFinding(rs.getString(1),rs.getString(2),
                rs.getObject(3,LocalDate.class),rs.getTimestamp(4)==null ? null : rs.getTimestamp(4).toInstant(),rs.getLong(5)));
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
                + "and (:admin=true or " + FindingScope.predicate("f",":userId",":userId") + ") ";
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

