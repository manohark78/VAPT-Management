package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.FindingComment;
import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingObservation;
import com.company.vapt.report.domain.ReportSectionId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * Routes all observation reads and writes to the section's dedicated physical observation table.
 * Table names are strictly resolved from {@link ObservationTableRegistry} (never user input).
 */
@Repository
public class SectionObservationRepository {

    private static final Map<String, String> AGGREGATABLE_COLUMNS = Map.of(
            "riskRating", "o.risk_rating",
            "complianceStatus", "o.compliance_status",
            "applicationName", "o.application_name",
            "appTag", "o.app_tag",
            "environment", "o.environment",
            "riskScore", "o.risk_score",
            "severity", "o.severity",
            "asset", "o.asset",
            "publicFacingApplication", "o.public_facing_application"
    );

    private final EntityManager em;
    private final ObservationTableRegistry registry;
    private final JdbcTemplate jdbc;

    public SectionObservationRepository(EntityManager em, ObservationTableRegistry registry, JdbcTemplate jdbc) {
        this.em = em;
        this.registry = registry;
        this.jdbc = jdbc;
    }

    public void saveAll(String sectionId, Collection<FindingObservation> observations) {
        if (observations == null || observations.isEmpty()) return;
        ReportSectionId section = ReportSectionId.valueOf(sectionId);
        for (String table : registry.writeTablesFor(section)) insertBatch(table, observations);
    }

    /** Safe routing metadata for bounded persistence diagnostics. */
    public List<String> writeTargets(String sectionId) {
        return registry.writeTablesFor(ReportSectionId.valueOf(sectionId));
    }

    private void insertBatch(String table, Collection<FindingObservation> observations) {
        String sql = "INSERT INTO " + table + " ("
                + "id, finding_id, import_batch_id, report_section_id, report_import_record_id, "
                + "classification, previous_state_classification, identity_issue, observed_at, "
                + "source_values, risk_rating, risk_score, compliance_status, severity, finding_type, port, "
                + "results, targets, display_name, app_tag, ip_address, application_name, environment, "
                + "owned_by, application_id, remediation_date, sla_due_at, headcount_email, cm4, cm5, cm6, "
                + "plan_application_owner_1, plan_application_owner_2, asset, public_facing_application, enrichment_run_id"
                + ") VALUES ("
                + String.join(",", Collections.nCopies(36, "?"))
                + ")";
        jdbc.batchUpdate(sql, observations, 250, (statement, o) -> {
            Object[] values = {o.getId(), o.getFinding() == null ? null : o.getFinding().getId(),
                    o.getImportBatch().getId(), o.getReportSection().getId(),
                    o.getSourceRecord() == null ? null : o.getSourceRecord().getId(), o.getClassification(),
                    o.getPreviousStateClassification(), o.getIdentityIssue(), Timestamp.from(o.getObservedAt()),
                    o.getSourceValues(), o.getRiskRating(), o.getRiskScore(), o.getComplianceStatus(), o.getSeverity(),
                    o.getFindingType(), o.getPort(), o.getResults(), o.getTargets(), o.getDisplayName(), o.getAppTag(),
                    o.getIpAddress(), o.getApplicationName(), o.getEnvironment(), o.getOwnedBy(), o.getApplicationId(),
                    o.getRemediationDate(), o.getSlaDueAt() == null ? null : Timestamp.from(o.getSlaDueAt()),
                    o.getHeadcountEmail(), o.getCm4(), o.getCm5(), o.getCm6(), o.getPlanApplicationOwner1(),
                    o.getPlanApplicationOwner2(), o.getAsset(), o.getPublicFacingApplication(), o.getEnrichmentRunId()};
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
        });
    }

    @SuppressWarnings("unchecked")
    public List<Finding> findOpenMissingFromBatch(String sectionId, UUID batchId, UUID afterFindingId, int limit) {
        String table = registry.tableFor(sectionId);
        String cursor = afterFindingId == null ? "" : "and f.id>:afterFindingId ";
        Query query = em.createNativeQuery("select f.* from finding f where f.report_section_id=:sectionId "
                + "and f.lifecycle_state='OPEN' "
                + "and not exists (select r.id from report_import_record r where r.import_batch_id=:batchId and r.source_identity=f.source_uid) "
                + "and not exists (select o.id from " + table + " o where o.import_batch_id=:batchId and o.finding_id=f.id) "
                + "and not exists (select other.id from finding other where other.report_section_id=f.report_section_id "
                + "and other.source_uid=f.source_uid and other.id<>f.id) " + cursor + "order by f.id asc", Finding.class)
                .setParameter("sectionId", sectionId).setParameter("batchId", batchId).setMaxResults(Math.max(1, Math.min(1000, limit)));
        if (afterFindingId != null) query.setParameter("afterFindingId", afterFindingId);
        return query.getResultList();
    }

    @SuppressWarnings("unchecked")
    public List<FindingObservation> findByImportBatchIdOrderBySourceRow(String sectionId, UUID batchId) {
        String table = registry.tableFor(sectionId);
        return em.createNativeQuery(
                        "select o.* from " + table + " o "
                                + "left join report_import_record rr on rr.id = o.report_import_record_id "
                                + "where o.import_batch_id = :batchId "
                                + "order by rr.source_row_number asc, o.id asc",
                        FindingObservation.class)
                .setParameter("batchId", batchId)
                .getResultList();
    }

    @SuppressWarnings("unchecked")
    public List<FindingObservation> findByFindingIdOrderByObservedAtDesc(String sectionId, UUID findingId) {
        String table = registry.tableFor(sectionId);
        return em.createNativeQuery(
                        "select o.* from " + table + " o where o.finding_id = :findingId order by o.observed_at desc, o.id desc",
                        FindingObservation.class)
                .setParameter("findingId", findingId)
                .getResultList();
    }

    @SuppressWarnings("unchecked")
    public Optional<FindingObservation> findFirstByFindingIdOrderByObservedAtDesc(String sectionId, UUID findingId) {
        String table = registry.tableFor(sectionId);
        List<FindingObservation> rows = em.createNativeQuery(
                        "select o.* from " + table + " o where o.finding_id = :findingId order by o.observed_at desc, o.id desc limit 1",
                        FindingObservation.class)
                .setParameter("findingId", findingId)
                .getResultList();
        return rows.stream().findFirst();
    }

    @SuppressWarnings("unchecked")
    public Optional<FindingObservation> findFirstByFindingIdAndClassificationOrderByObservedAtDesc(
            String sectionId, UUID findingId, String classification) {
        String table = registry.tableFor(sectionId);
        List<FindingObservation> rows = em.createNativeQuery(
                        "select o.* from " + table + " o where o.finding_id = :findingId and o.classification = :classification order by o.observed_at desc, o.id desc limit 1",
                        FindingObservation.class)
                .setParameter("findingId", findingId)
                .setParameter("classification", classification)
                .getResultList();
        return rows.stream().findFirst();
    }

    @SuppressWarnings("unchecked")
    public List<FindingObservation> findLatestForFindings(String sectionId, Collection<UUID> findingIds) {
        if (findingIds == null || findingIds.isEmpty()) return List.of();
        String table = registry.tableFor(sectionId);
        return em.createNativeQuery(
                        "select o.* from " + table + " o where o.finding_id in (:findingIds) "
                                + "and not exists (select 1 from " + table + " later "
                                + "where later.finding_id = o.finding_id and (later.observed_at > o.observed_at "
                                + "or (later.observed_at = o.observed_at and later.id > o.id)))",
                        FindingObservation.class)
                .setParameter("findingIds", findingIds)
                .getResultList();
    }

    public long countByImportBatchId(String sectionId, UUID batchId) {
        String table = registry.tableFor(sectionId);
        Object count = em.createNativeQuery("select count(*) from " + table + " where import_batch_id = :batchId")
                .setParameter("batchId", batchId)
                .getSingleResult();
        return ((Number) count).longValue();
    }

    @SuppressWarnings("unchecked")
    public Page<FindingObservation> findCurrentPage(String sectionId, boolean admin, Long userId,
            String ip, String application, String appTag, String riskRating, String compliance,
            String environment, String query, String severity, String sortBy, String direction, Pageable pageable) {
        String table = registry.tableFor(sectionId);
        String where = "where o.report_section_id=:sectionId and b.is_active=true "
                + "and (:ip is null or lower(o.ip_address)=lower(cast(:ip as varchar))) "
                + "and (:application is null or lower(o.application_name)=lower(cast(:application as varchar))) "
                + "and (:appTag is null or lower(case when o.report_section_id='APPSEC_FINDINGS_PT' then f.source_uid else o.app_tag end)=lower(cast(:appTag as varchar))) "
                + "and (:riskRating is null or lower(o.risk_rating)=lower(cast(:riskRating as varchar))) "
                + "and (:severity is null or lower(o.severity)=lower(cast(:severity as varchar))) "
                + "and (:compliance is null or lower(o.compliance_status)=lower(cast(:compliance as varchar))) "
                + "and (:environment is null or lower(o.environment)=lower(cast(:environment as varchar))) "
                + "and (:query is null or lower(coalesce(o.display_name,'')) like concat('%',lower(cast(:query as varchar)),'%') "
                + "     or lower(coalesce(o.source_values,'')) like concat('%',lower(cast(:query as varchar)),'%')) "
                + "and (:admin=true or (o.finding_id is not null and exists "
                + "     (select 1 from user_scope s where s.user_id=:userId "
                + "      and ((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) "
                + "        or (s.application_name is not null and lower(s.application_name)=lower(o.application_name)))))) ";

        String orderBy = "order by "
                + "case when :sortBy='riskRating' and :direction='asc' then o.risk_rating end asc, "
                + "case when :sortBy='riskRating' and :direction='desc' then o.risk_rating end desc, "
                + "case when :sortBy='severity' and :direction='asc' then o.severity end asc, "
                + "case when :sortBy='severity' and :direction='desc' then o.severity end desc, "
                + "case when :sortBy='appTag' and :direction='asc' then o.app_tag end asc, "
                + "case when :sortBy='appTag' and :direction='desc' then o.app_tag end desc, "
                + "case when :sortBy='applicationName' and :direction='asc' then o.application_name end asc, "
                + "case when :sortBy='applicationName' and :direction='desc' then o.application_name end desc, "
                + "case when :sortBy='ipAddress' and :direction='asc' then o.ip_address end asc, "
                + "case when :sortBy='ipAddress' and :direction='desc' then o.ip_address end desc, "
                + "case when :sortBy='environment' and :direction='asc' then o.environment end asc, "
                + "case when :sortBy='environment' and :direction='desc' then o.environment end desc, "
                + "case when :sortBy='sourceRecord.sourceRowNumber' and :direction='asc' then rr.source_row_number end asc, "
                + "case when :sortBy='sourceRecord.sourceRowNumber' and :direction='desc' then rr.source_row_number end desc, "
                + "case when :sortBy='observedAt' and :direction='asc' then o.observed_at end asc, "
                + "case when :sortBy='observedAt' and :direction='desc' then o.observed_at end desc, "
                + "o.id asc";

        String dataSql = "select o.* from " + table + " o join import_batch b on b.id=o.import_batch_id "
                + "left join finding f on f.id=o.finding_id "
                + "left join report_import_record rr on rr.id=o.report_import_record_id " + where + orderBy;
        String countSql = "select count(*) from " + table + " o join import_batch b on b.id=o.import_batch_id "
                + "left join finding f on f.id=o.finding_id " + where;

        Query dataQuery = em.createNativeQuery(dataSql, FindingObservation.class)
                .setParameter("sortBy", sortBy)
                .setParameter("direction", direction);
        Query countQuery = em.createNativeQuery(countSql);
        bindFilterParams(dataQuery, sectionId, admin, userId, ip, application, appTag, riskRating, severity, compliance, environment, query);
        bindFilterParams(countQuery, sectionId, admin, userId, ip, application, appTag, riskRating, severity, compliance, environment, query);

        dataQuery.setFirstResult((int) pageable.getOffset()).setMaxResults(pageable.getPageSize());
        List<FindingObservation> content = dataQuery.getResultList();
        long total = ((Number) countQuery.getSingleResult()).longValue();
        return new PageImpl<>(content, pageable, total);
    }

    @SuppressWarnings("unchecked")
    public List<Object[]> aggregateColumn(String sectionId, String columnKey, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        String col = AGGREGATABLE_COLUMNS.get(columnKey);
        if (col == null) throw new IllegalArgumentException("Unsupported aggregate column: " + columnKey);
        String table = registry.tableFor(sectionId);
        String extra = "severity".equals(columnKey) ? "" : "o.finding_id is not null and ";
        String sql = "select " + col + ", count(o.id) from " + table + " o join import_batch b on b.id=o.import_batch_id "
                + "where " + extra + "o.report_section_id=:sectionId and b.is_active=true "
                + dashboardFilterPredicate(false)
                + "group by " + col;
        Query q = em.createNativeQuery(sql);
        bindDashboardParams(q, sectionId, admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing);
        return q.getResultList();
    }

    @SuppressWarnings("unchecked")
    public List<Object[]> aggregateLifecycle(String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        String table = registry.tableFor(sectionId);
        String sql = "select f.lifecycle_state, count(f.id) from finding f where f.report_section_id=:sectionId "
                + "and exists (select 1 from " + table + " o join import_batch b on b.id=o.import_batch_id "
                + "where o.finding_id=f.id and b.is_active=true "
                + dashboardFilterPredicate(true)
                + ") group by f.lifecycle_state";
        Query q = em.createNativeQuery(sql);
        bindDashboardParams(q, sectionId, admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing);
        return q.getResultList();
    }

    @SuppressWarnings("unchecked")
    public List<Object[]> aggregateCurrentActions(String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        String table = registry.tableFor(sectionId);
        String sql = "select a.action_type, count(a.id) from finding_remediation_action a "
                + "join finding f on f.id=a.finding_id "
                + "where a.action_type<>'REMEDIATION_DATE' and f.report_section_id=:sectionId "
                + "and not exists (select 1 from finding_remediation_action newer "
                + "where newer.finding_id=a.finding_id and newer.created_at>a.created_at and newer.action_type<>'REMEDIATION_DATE') "
                + "and exists (select 1 from " + table + " o join import_batch b on b.id=o.import_batch_id "
                + "where o.finding_id=f.id and b.is_active=true "
                + dashboardFilterPredicate(true)
                + ") group by a.action_type";
        Query q = em.createNativeQuery(sql);
        bindDashboardParams(q, sectionId, admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing);
        return q.getResultList();
    }

    public long countCurrentWithoutRemediation(String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        String table = registry.tableFor(sectionId);
        String sql = "select count(f.id) from finding f where f.report_section_id=:sectionId and f.lifecycle_state='OPEN' "
                + "and exists (select 1 from " + table + " o join import_batch b on b.id=o.import_batch_id "
                + "where o.finding_id=f.id and b.is_active=true "
                + dashboardFilterPredicate(true)
                + ") and not exists (select 1 from finding_remediation_action a where a.finding_id=f.id and a.action_type<>'REMEDIATION_DATE')";
        Query q = em.createNativeQuery(sql);
        bindDashboardParams(q, sectionId, admin, userId, application, appTag, riskRating, compliance, environment, asset, publicFacing);
        return ((Number) q.getSingleResult()).longValue();
    }

    @SuppressWarnings("unchecked")
    public Page<FindingObservation> findLatestAsOf(String sectionId, Instant asOf, boolean admin, Long userId, Pageable pageable) {
        String table = registry.tableFor(sectionId);
        String where = "where o.finding_id is not null and o.report_section_id=:sectionId and o.observed_at<=:asOf "
                + "and not exists (select 1 from " + table + " later where later.finding_id=o.finding_id "
                + "and later.observed_at<=:asOf and (later.observed_at>o.observed_at "
                + "or (later.observed_at=o.observed_at and later.id>o.id))) "
                + "and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId "
                + "and ((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) "
                + "or (s.application_name is not null and lower(s.application_name)=lower(o.application_name))))) ";
        Query data = em.createNativeQuery("select o.* from " + table + " o " + where + "order by o.observed_at desc, o.id asc",
                        FindingObservation.class)
                .setParameter("sectionId", sectionId).setParameter("asOf", Timestamp.from(asOf))
                .setParameter("admin", admin).setParameter("userId", userId)
                .setFirstResult((int) pageable.getOffset()).setMaxResults(pageable.getPageSize());
        Query count = em.createNativeQuery("select count(*) from " + table + " o " + where)
                .setParameter("sectionId", sectionId).setParameter("asOf", Timestamp.from(asOf))
                .setParameter("admin", admin).setParameter("userId", userId);
        return new PageImpl<>(data.getResultList(), pageable, ((Number) count.getSingleResult()).longValue());
    }

    public boolean existsCurrentContext(String sectionId, String ip, String application, String appTag, boolean admin, Long userId) {
        String table = registry.tableFor(sectionId);
        Object result = em.createNativeQuery(
                        "select count(*) from " + table + " o join import_batch b on b.id=o.import_batch_id "
                                + "where o.report_section_id=:sectionId and b.is_active=true "
                                + "and lower(o.ip_address)=lower(cast(:ip as varchar)) "
                                + "and lower(o.application_name)=lower(cast(:application as varchar)) "
                                + "and lower(o.app_tag)=lower(cast(:appTag as varchar)) "
                                + "and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId "
                                + "and ((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) "
                                + "or (s.application_name is not null and lower(s.application_name)=lower(o.application_name)))))")
                .setParameter("sectionId", sectionId).setParameter("ip", ip).setParameter("application", application)
                .setParameter("appTag", appTag).setParameter("admin", admin).setParameter("userId", userId)
                .getSingleResult();
        return ((Number) result).longValue() > 0;
    }

    @SuppressWarnings("unchecked")
    public Page<Object[]> pivotGroups(String sectionId, boolean admin, Long userId, String ip, String application,
            String appTag, String riskRating, String severity, String compliance, String environment, String query, Pageable pageable) {
        String table = registry.tableFor(sectionId);
        String where = "where b.is_active=true and o.report_section_id=:sectionId "
                + "and (:ip is null or lower(o.ip_address)=lower(cast(:ip as varchar))) "
                + "and (:application is null or lower(o.application_name)=lower(cast(:application as varchar))) "
                + "and (:appTag is null or lower(case when o.report_section_id='APPSEC_FINDINGS_PT' then f.source_uid else o.app_tag end)=lower(cast(:appTag as varchar))) "
                + "and (:riskRating is null or lower(o.risk_rating)=lower(cast(:riskRating as varchar))) "
                + "and (:severity is null or lower(o.severity)=lower(cast(:severity as varchar))) "
                + "and (:compliance is null or lower(o.compliance_status)=lower(cast(:compliance as varchar))) "
                + "and (:environment is null or lower(o.environment)=lower(cast(:environment as varchar))) "
                + "and (:asset is null or lower(o.asset)=lower(cast(:asset as varchar))) "
                + "and (:publicFacing is null or lower(o.public_facing_application)=lower(cast(:publicFacing as varchar))) "
                + "and (:query is null or lower(coalesce(o.display_name,'')) like concat('%',lower(cast(:query as varchar)),'%') or lower(f.source_uid) like concat('%',lower(cast(:query as varchar)),'%')) "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(o.application_name))))) ";

        String selectSql = "select coalesce(o.ip_address,''),coalesce(o.application_name,''),"
                + "case when o.report_section_id='APPSEC_FINDINGS_PT' then f.source_uid else coalesce(o.app_tag,'') end,"
                + "count(distinct case when lower(case when o.report_section_id='APPSEC_FINDINGS_PT' then o.severity else o.risk_rating end)='critical' then f.id end),"
                + "count(distinct case when lower(case when o.report_section_id='APPSEC_FINDINGS_PT' then o.severity else o.risk_rating end)='high' then f.id end),"
                + "count(distinct case when lower(case when o.report_section_id='APPSEC_FINDINGS_PT' then o.severity else o.risk_rating end)='medium' then f.id end),"
                + "count(distinct case when lower(case when o.report_section_id='APPSEC_FINDINGS_PT' then o.severity else o.risk_rating end)='low' then f.id end),"
                + "count(distinct f.id), count(distinct c.id),"
                + "(select c2.comment_text from finding_comment c2 join " + table + " o2 on o2.finding_id=c2.finding_id "
                + "join import_batch b2 on b2.id=o2.import_batch_id and b2.is_active=true "
                + "where c2.deleted=false and c2.report_section_id=o.report_section_id "
                + "and lower(coalesce(o2.ip_address,''))=lower(coalesce(o.ip_address,'')) "
                + "and lower(coalesce(o2.application_name,''))=lower(coalesce(o.application_name,'')) "
                + "and lower(coalesce(o2.app_tag,''))=lower(coalesce(o.app_tag,'')) order by c2.created_at desc, c2.id desc limit 1),"
                + "(select c3.actor_user_id from finding_comment c3 join " + table + " o3 on o3.finding_id=c3.finding_id "
                + "join import_batch b3 on b3.id=o3.import_batch_id and b3.is_active=true "
                + "where c3.deleted=false and c3.report_section_id=o.report_section_id "
                + "and lower(coalesce(o3.ip_address,''))=lower(coalesce(o.ip_address,'')) "
                + "and lower(coalesce(o3.application_name,''))=lower(coalesce(o.application_name,'')) "
                + "and lower(coalesce(o3.app_tag,''))=lower(coalesce(o.app_tag,'')) order by c3.created_at desc, c3.id desc limit 1),"
                + "(select c4.created_at from finding_comment c4 join " + table + " o4 on o4.finding_id=c4.finding_id "
                + "join import_batch b4 on b4.id=o4.import_batch_id and b4.is_active=true "
                + "where c4.deleted=false and c4.report_section_id=o.report_section_id "
                + "and lower(coalesce(o4.ip_address,''))=lower(coalesce(o.ip_address,'')) "
                + "and lower(coalesce(o4.application_name,''))=lower(coalesce(o.application_name,'')) "
                + "and lower(coalesce(o4.app_tag,''))=lower(coalesce(o.app_tag,'')) order by c4.created_at desc, c4.id desc limit 1) "
                + "from " + table + " o join import_batch b on b.id=o.import_batch_id join finding f on f.id=o.finding_id "
                + "left join finding_comment c on c.finding_id=f.id and c.report_section_id=o.report_section_id and c.deleted=false "
                + where
                + "group by coalesce(o.ip_address,''),coalesce(o.application_name,''),"
                + "case when o.report_section_id='APPSEC_FINDINGS_PT' then f.source_uid else coalesce(o.app_tag,'') end "
                + "order by 1,2,3";

        String countSql = "select count(*) from (select coalesce(o.ip_address,''),coalesce(o.application_name,''),"
                + "case when o.report_section_id='APPSEC_FINDINGS_PT' then f.source_uid else coalesce(o.app_tag,'') end "
                + "from " + table + " o join import_batch b on b.id=o.import_batch_id join finding f on f.id=o.finding_id "
                + where
                + "group by coalesce(o.ip_address,''),coalesce(o.application_name,''),"
                + "case when o.report_section_id='APPSEC_FINDINGS_PT' then f.source_uid else coalesce(o.app_tag,'') end) grouped_rows";

        Query dataQuery = em.createNativeQuery(selectSql)
                .setFirstResult((int) pageable.getOffset()).setMaxResults(pageable.getPageSize());
        Query countQuery = em.createNativeQuery(countSql);
        bindFilterParams(dataQuery, sectionId, admin, userId, ip, application, appTag, riskRating, severity, compliance, environment, query);
        bindFilterParams(countQuery, sectionId, admin, userId, ip, application, appTag, riskRating, severity, compliance, environment, query);
        return new PageImpl<>(dataQuery.getResultList(), pageable, ((Number) countQuery.getSingleResult()).longValue());
    }

    @SuppressWarnings("unchecked")
    public Page<Object[]> commentIpGroups(String sectionId, boolean admin, Long userId, Pageable pageable) {
        String table = registry.tableFor(sectionId);
        String where = "where o.report_section_id=:sectionId and b.is_active=true "
                + "and o.finding_id is not null and o.ip_address is not null "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(o.application_name))))) ";
        Query data = em.createNativeQuery(
                        "select o.ip_address, count(distinct o.finding_id) from " + table + " o "
                                + "join import_batch b on b.id=o.import_batch_id " + where
                                + "group by o.ip_address order by lower(o.ip_address), o.ip_address")
                .setParameter("sectionId", sectionId).setParameter("admin", admin).setParameter("userId", userId)
                .setFirstResult((int) pageable.getOffset()).setMaxResults(pageable.getPageSize());
        Query count = em.createNativeQuery(
                        "select count(*) from (select o.ip_address from " + table + " o "
                                + "join import_batch b on b.id=o.import_batch_id " + where
                                + "group by o.ip_address) visible_ips")
                .setParameter("sectionId", sectionId).setParameter("admin", admin).setParameter("userId", userId);
        return new PageImpl<>(data.getResultList(), pageable, ((Number) count.getSingleResult()).longValue());
    }

    @SuppressWarnings("unchecked")
    public Page<Object[]> commentApplicationGroups(String sectionId, String ipAddress, boolean admin, Long userId, Pageable pageable) {
        String table = registry.tableFor(sectionId);
        String where = "where o.report_section_id=:sectionId and b.is_active=true "
                + "and o.finding_id is not null and o.ip_address is not null and o.application_name is not null "
                + "and lower(o.ip_address)=lower(cast(:ipAddress as varchar)) "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId and "
                + "((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) or "
                + "(s.application_name is not null and lower(s.application_name)=lower(o.application_name))))) ";
        Query data = em.createNativeQuery(
                        "select o.application_name, count(distinct o.finding_id) from " + table + " o "
                                + "join import_batch b on b.id=o.import_batch_id " + where
                                + "group by o.application_name order by lower(o.application_name), o.application_name")
                .setParameter("sectionId", sectionId).setParameter("ipAddress", ipAddress)
                .setParameter("admin", admin).setParameter("userId", userId)
                .setFirstResult((int) pageable.getOffset()).setMaxResults(pageable.getPageSize());
        Query count = em.createNativeQuery(
                        "select count(*) from (select o.application_name from " + table + " o "
                                + "join import_batch b on b.id=o.import_batch_id " + where
                                + "group by o.application_name) visible_applications")
                .setParameter("sectionId", sectionId).setParameter("ipAddress", ipAddress)
                .setParameter("admin", admin).setParameter("userId", userId);
        return new PageImpl<>(data.getResultList(), pageable, ((Number) count.getSingleResult()).longValue());
    }

    @SuppressWarnings("unchecked")
    public List<Object[]> summarizeCurrentRemediationByAppTags(String sectionId, boolean admin, Long userId,
            Collection<String> appTags, String ip, String application, String appTag, String riskRating,
            String severity, String compliance, String environment, String query) {
        if (appTags == null || appTags.isEmpty()) return List.of();
        String table = registry.tableFor(sectionId);
        String sql = "select coalesce(o.app_tag,''),a.action_type,a.selected_date,count(distinct f.id) "
                + "from finding_remediation_action a "
                + "join finding f on f.id=a.finding_id "
                + "join " + table + " o on o.finding_id=f.id "
                + "join import_batch b on b.id=o.import_batch_id and b.is_active=true "
                + "where o.report_section_id=:sectionId and coalesce(o.app_tag,'') in (:appTags) "
                + "and (:ip is null or lower(o.ip_address)=lower(cast(:ip as varchar))) "
                + "and (:application is null or lower(o.application_name)=lower(cast(:application as varchar))) "
                + "and (:appTag is null or lower(o.app_tag)=lower(cast(:appTag as varchar))) "
                + "and (:riskRating is null or lower(o.risk_rating)=lower(cast(:riskRating as varchar))) "
                + "and (:severity is null or lower(o.severity)=lower(cast(:severity as varchar))) "
                + "and (:compliance is null or lower(o.compliance_status)=lower(cast(:compliance as varchar))) "
                + "and (:environment is null or lower(o.environment)=lower(cast(:environment as varchar))) "
                + "and (:query is null or lower(coalesce(o.display_name,'')) like concat('%',lower(cast(:query as varchar)),'%') or lower(f.source_uid) like concat('%',lower(cast(:query as varchar)),'%')) "
                + "and (:admin=true or exists(select 1 from user_scope s where s.user_id=:userId "
                + "and ((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) "
                + "or (s.application_name is not null and lower(s.application_name)=lower(o.application_name))))) "
                + "and not exists(select 1 from finding_remediation_action newer where newer.finding_id=a.finding_id "
                + "and ((a.action_type='REMEDIATION_DATE' and newer.action_type='REMEDIATION_DATE') "
                + "or (a.action_type<>'REMEDIATION_DATE' and newer.action_type<>'REMEDIATION_DATE')) "
                + "and (newer.created_at>a.created_at or (newer.created_at=a.created_at and newer.id>a.id))) "
                + "group by coalesce(o.app_tag,''),a.action_type,a.selected_date "
                + "order by coalesce(o.app_tag,''),a.action_type,a.selected_date";
        Query q = em.createNativeQuery(sql).setParameter("appTags", appTags);
        bindFilterParams(q, sectionId, admin, userId, ip, application, appTag, riskRating, severity, compliance, environment, query);
        return q.getResultList();
    }

    @SuppressWarnings("unchecked")
    public Page<FindingComment> findCurrentAuthorizedCommentsFiltered(String sectionId, boolean admin, Long userId,
            String ip, String application, String appTag, Pageable pageable) {
        String table = registry.tableFor(sectionId);
        String where = "where c.report_section_id=:sectionId "
                + "and (:ip is null or lower(c.ip_address)=lower(cast(:ip as varchar))) "
                + "and (:application is null or lower(c.application_name)=lower(cast(:application as varchar))) "
                + "and (:appTag is null or lower(c.app_tag)=lower(cast(:appTag as varchar))) "
                + "and exists (select 1 from " + table + " o join import_batch b on b.id=o.import_batch_id "
                + "where o.report_section_id=c.report_section_id and b.is_active=true "
                + "and lower(o.ip_address)=lower(c.ip_address) and lower(o.application_name)=lower(c.application_name) "
                + "and lower(o.app_tag)=lower(c.app_tag) "
                + "and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId "
                + "and ((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) "
                + "or (s.application_name is not null and lower(s.application_name)=lower(o.application_name)))))) ";
        Query data = em.createNativeQuery("select c.* from finding_comment c " + where + "order by c.created_at desc",
                        FindingComment.class)
                .setParameter("sectionId", sectionId).setParameter("admin", admin).setParameter("userId", userId)
                .setParameter("ip", ip).setParameter("application", application).setParameter("appTag", appTag)
                .setFirstResult((int) pageable.getOffset()).setMaxResults(pageable.getPageSize());
        Query count = em.createNativeQuery("select count(*) from finding_comment c " + where)
                .setParameter("sectionId", sectionId).setParameter("admin", admin).setParameter("userId", userId)
                .setParameter("ip", ip).setParameter("application", application).setParameter("appTag", appTag);
        return new PageImpl<>(data.getResultList(), pageable, ((Number) count.getSingleResult()).longValue());
    }

    private String dashboardFilterPredicate(boolean withPrefixAnd) {
        return (withPrefixAnd ? "and " : "")
                + "(:application is null or lower(o.application_name)=lower(cast(:application as varchar))) "
                + "and (:appTag is null or lower(o.app_tag)=lower(cast(:appTag as varchar))) "
                + "and (:riskRating is null or lower(o.risk_rating)=lower(cast(:riskRating as varchar))) "
                + "and (:compliance is null or lower(o.compliance_status)=lower(cast(:compliance as varchar))) "
                + "and (:environment is null or lower(o.environment)=lower(cast(:environment as varchar))) "
                + "and (:asset is null or lower(o.asset)=lower(cast(:asset as varchar))) "
                + "and (:publicFacing is null or lower(o.public_facing_application)=lower(cast(:publicFacing as varchar))) "
                + "and (:admin=true or exists (select 1 from user_scope s where s.user_id=:userId "
                + "and ((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address)) "
                + "or (s.application_name is not null and lower(s.application_name)=lower(o.application_name))))) ";
    }

    private void bindDashboardParams(Query q, String sectionId, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance, String environment,
            String asset, String publicFacing) {
        q.setParameter("sectionId", sectionId).setParameter("admin", admin).setParameter("userId", userId)
                .setParameter("application", application).setParameter("appTag", appTag)
                .setParameter("riskRating", riskRating).setParameter("compliance", compliance)
                .setParameter("environment", environment).setParameter("asset", asset)
                .setParameter("publicFacing", publicFacing);
    }

    private void bindFilterParams(Query q, String sectionId, boolean admin, Long userId,
            String ip, String application, String appTag, String riskRating, String severity,
            String compliance, String environment, String query) {
        q.setParameter("sectionId", sectionId).setParameter("admin", admin).setParameter("userId", userId)
                .setParameter("ip", ip).setParameter("application", application).setParameter("appTag", appTag)
                .setParameter("riskRating", riskRating).setParameter("severity", severity)
                .setParameter("compliance", compliance).setParameter("environment", environment)
                .setParameter("query", query);
    }
}
