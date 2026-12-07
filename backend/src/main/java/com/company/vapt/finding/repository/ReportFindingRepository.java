package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingObservation;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.entity.ReportSection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;

/** Current-state findings and their batch history, isolated by canonical ReportType. */
@Repository
public class ReportFindingRepository {
    private static final List<String> TRACKED_FIELDS = List.of("source_values", "risk_rating", "risk_score",
            "compliance_status", "severity", "finding_type", "port", "results", "targets", "display_name",
            "primary_owner", "title", "detailed_finding_description", "app_tag", "ip_address", "hostname",
            "application_name", "environment", "owned_by", "application_id",
            "remediation_date", "sla_due_at", "owner_email", "cm4", "cm5", "cm6",
            "plan_application_owner_1", "plan_application_owner_2", "asset", "public_facing_application");

    private final JdbcTemplate jdbc;

    public ReportFindingRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Finding> findByIdentityIn(ReportType type, Collection<String> identities) {
        if (identities.isEmpty()) return List.of();
        String col = type.getIdentityColumn();
        String marks = String.join(",", Collections.nCopies(identities.size(), "?"));
        return jdbc.query("select * from " + findingTable(type) + " where " + col + " in (" + marks + ")",
                (rs,n) -> map(rs,type), identities.toArray());
    }

    /** Upserts current values, the batch-presence row, and tracked field deltas atomically. */
    public Finding applyBatch(ReportType type, UUID batchId, Finding finding,
            FindingObservation.SnapshotValues snapshot, String classification, UUID enrichmentRunId) {
        String table = findingTable(type);
        Map<String,Object> values = values(snapshot);
        boolean exists = jdbc.queryForObject("select count(*) from " + table + " where id=?", Long.class, finding.getId()) > 0;
        Instant now = Instant.now();
        String identityColumn = type.getIdentityColumn();
        if (!exists) {
            List<String> columns = new ArrayList<>(List.of("id", identityColumn));
            columns.addAll(TRACKED_FIELDS);
            columns.addAll(List.of("enrichment_run_id", "lifecycle_state", "first_seen_batch_id", "last_seen_batch_id",
                    "closed_batch_id", "reopen_count", "enrichment_batch_id", "created_at", "updated_at", "closed_at", "closed_by_user_id", "closed_reason"));
            String marks = String.join(",", Collections.nCopies(columns.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(finding.getId()); args.add(finding.getSourceUid());
            for (String field : TRACKED_FIELDS) args.add(values.get(field));
            args.add(enrichmentRunId); args.add(finding.getLifecycleState()); args.add(batchId); args.add(batchId);
            args.add(null); args.add(0); args.add(batchId); args.add(Timestamp.from(finding.getCreatedAt()));
            args.add(Timestamp.from(now)); args.add(timestamp(finding.getClosedAt())); args.add(finding.getClosedByUserId()); args.add(finding.getClosedReason());
            jdbc.update("insert into " + table + " (" + String.join(",", columns) + ") values (" + marks + ")", args.toArray());
        } else {
            Map<String,Object> before = jdbc.queryForMap("select " + String.join(",", TRACKED_FIELDS) + " from " + table + " where id=?", finding.getId());
            List<String> sets = new ArrayList<>(); List<Object> args = new ArrayList<>();
            for (String field : TRACKED_FIELDS) { sets.add(field + "=?"); args.add(values.get(field)); }
            sets.add("enrichment_run_id=?"); args.add(enrichmentRunId);
            sets.add("last_seen_batch_id=?"); args.add(batchId);
            sets.add("enrichment_batch_id=?"); args.add(batchId);
            sets.add("lifecycle_state=?"); args.add(finding.getLifecycleState());
            sets.add("closed_at=?"); args.add(timestamp(finding.getClosedAt()));
            sets.add("closed_by_user_id=?"); args.add(finding.getClosedByUserId());
            sets.add("closed_reason=?"); args.add(finding.getClosedReason());
            sets.add("closed_batch_id=case when lifecycle_state='CLOSED' and ?='OPEN' then null when ?='CLOSED' then ? else closed_batch_id end");
            args.add(finding.getLifecycleState()); args.add(finding.getLifecycleState()); args.add(batchId);
            sets.add("reopen_count=case when lifecycle_state='CLOSED' and ?='OPEN' then reopen_count+1 else reopen_count end");
            args.add(finding.getLifecycleState());
            sets.add("updated_at=?"); args.add(Timestamp.from(now)); args.add(finding.getId());
            jdbc.update("update " + table + " set " + String.join(",", sets) + " where id=?", args.toArray());
            for (String field : TRACKED_FIELDS) {
                Object oldValue = before.get(field), newValue = values.get(field);
                if (!Objects.equals(string(oldValue), string(newValue))) {
                    jdbc.update("insert into " + type.name() + "_finding_change (id,finding_id,batch_id,field_name,old_value,new_value) values (?,?,?,?,?,?)",
                            UUID.randomUUID(), finding.getId(), batchId, field, string(oldValue), string(newValue));
                }
            }
        }
        recordPresence(type,finding.getId(),batchId,classification);
        return finding;
    }

    public List<Finding> findOpenMissingFromBatch(ReportType type, UUID batchId, UUID afterId, int limit) {
        String sql = "select f.* from " + findingTable(type) + " f where f.lifecycle_state='OPEN' "
                + "and (? is null or f.id>?) and not exists(select 1 from " + type.name()
                + "_batch_presence p where p.finding_id=f.id and p.batch_id=?) order by f.id limit ?";
        return jdbc.query(sql, (rs,n)->map(rs,type), afterId, afterId, batchId, limit);
    }

    public void recordPresence(ReportType type, UUID findingId, UUID batchId, String classification) {
        String table=type.name()+"_batch_presence";
        if(jdbc.queryForObject("select count(*) from "+table+" where finding_id=? and batch_id=?",Long.class,findingId,batchId)==0)
            jdbc.update("insert into " + table + " (finding_id,batch_id,classification) values (?,?,?)",findingId,batchId,classification);
    }

    public void updateLifecycle(ReportType type, Finding finding, UUID batchId) {
        jdbc.update("update " + findingTable(type) + " set lifecycle_state=?,closed_batch_id=?,closed_at=?,closed_by_user_id=?,closed_reason=?,updated_at=?,reopen_count=case when lifecycle_state='CLOSED' and ?='OPEN' then reopen_count+1 else reopen_count end where id=?",
                finding.getLifecycleState(), "CLOSED".equals(finding.getLifecycleState()) ? batchId : null,
                timestamp(finding.getClosedAt()), finding.getClosedByUserId(), finding.getClosedReason(),
                Timestamp.from(finding.getUpdatedAt()), finding.getLifecycleState(), finding.getId());
    }

    public boolean existsCurrentContext(ReportType type,String ip,String application,String tag,boolean admin,Long userId) {
        String sql="select count(*) from "+findingTable(type)+" f where lower(f.ip_address)=lower(?) and lower(f.application_name)=lower(?) and lower(f.app_tag)=lower(?) and (?=true or exists(select 1 from user_scope s where s.user_id=? and ((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) or (s.application_name is not null and lower(s.application_name)=lower(f.application_name)))))";
        return jdbc.queryForObject(sql,Long.class,ip,application,tag,admin,userId)>0;
    }

    public Optional<UUID> latestMissingBatch(ReportType type,UUID findingId) {
        return jdbc.query("select batch_id from "+type.name()+"_batch_presence where finding_id=? and classification='MISSING_FROM_COMPLETE_SNAPSHOT' order by batch_id desc limit 1",
                (rs,n)->rs.getObject(1,UUID.class),findingId).stream().findFirst();
    }

    private Finding map(ResultSet rs, ReportType type) throws SQLException {
        ReconciliationType identityType = type.getReconciliationType();
        ReportSection section = new ReportSection(type.name(), type.getDisplayName(), type.getDescription(), identityType, true);
        String identity = rs.getString(type.getIdentityColumn());
        Finding finding = new Finding(rs.getObject("id", UUID.class), section, identity, instant(rs,"created_at"));
        finding.restoreLifecycle(rs.getString("lifecycle_state"), instant(rs,"updated_at"), instant(rs,"closed_at"),
                rs.getString("closed_by_user_id"), rs.getString("closed_reason"));
        finding.restoreContext(rs.getString("ip_address"),rs.getString("application_name"),rs.getString("app_tag"));
        return finding;
    }

    private static Map<String,Object> values(FindingObservation.SnapshotValues s) {
        Map<String,Object> values = new LinkedHashMap<>();
        values.put("source_values",s.sourceValues()); values.put("risk_rating",s.riskRating()); values.put("risk_score",s.riskScore());
        values.put("compliance_status",s.complianceStatus()); values.put("severity",s.severity()); values.put("finding_type",s.findingType());
        values.put("port",s.port()); values.put("results",s.results()); values.put("targets",s.targets()); values.put("display_name",s.displayName());
        values.put("app_tag",s.appTag()); values.put("ip_address",s.ipAddress()); values.put("application_name",s.applicationName());
        values.put("environment",s.environment()); values.put("owned_by",s.ownedBy()); values.put("application_id",s.applicationId());
        values.put("remediation_date",s.remediationDate()); values.put("sla_due_at",timestamp(s.slaDueAt())); values.put("owner_email",s.ownerEmail());
        values.put("cm4",s.cm4()); values.put("cm5",s.cm5()); values.put("cm6",s.cm6());
        values.put("plan_application_owner_1",s.planApplicationOwner1()); values.put("plan_application_owner_2",s.planApplicationOwner2());
        values.put("asset",s.asset()); values.put("public_facing_application",s.publicFacingApplication());
        try {
            Map<String,String> source = JsonMapper.builder().build().readValue(s.sourceValues(),
                    JsonMapper.builder().build().getTypeFactory().constructMapType(Map.class,String.class,String.class));
            values.put("primary_owner",source.get("Primary Owner"));
            values.put("title",source.get("Title"));
            values.put("detailed_finding_description",source.get("Detailed Finding Description"));
            values.put("hostname",source.get("Hostname"));
        } catch (Exception invalidSource) {
            throw new IllegalArgumentException("Staged source values could not be decoded for finding persistence", invalidSource);
        }
        return values;
    }

    private static String findingTable(ReportType type) { return type.name() + "_finding"; }
    private static Timestamp timestamp(Instant value) { return value == null ? null : Timestamp.from(value); }
    private static Instant instant(ResultSet rs,String column) throws SQLException { Timestamp value=rs.getTimestamp(column); return value==null?null:value.toInstant(); }
    private static String string(Object value) { return value==null?null:value.toString(); }
}
