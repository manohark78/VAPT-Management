package com.company.vapt.finding.repository;

import com.company.vapt.user.service.FindingScope;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingSnapshotValues;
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
import com.company.vapt.common.database.PostgresBulkCopy;

/** Current-state findings and their batch history, isolated by canonical ReportType. */
@Repository
public class ReportFindingRepository {
    private static final JsonMapper SOURCE_JSON = JsonMapper.builder().build();
    private static final tools.jackson.databind.JavaType SOURCE_TYPE =
            SOURCE_JSON.getTypeFactory().constructMapType(Map.class, String.class, String.class);
    private static final List<String> TRACKED_FIELDS = List.of("source_values", "risk_rating", "risk_score",
            "compliance_status", "severity", "finding_type", "port", "results", "targets", "display_name",
            "primary_owner", "title", "detailed_finding_description", "app_tag", "ip_address", "hostname",
            "application_name", "environment", "owned_by", "application_id",
            "remediation_date", "sla_due_at", "owner_email", "cm4", "cm5", "cm6",
            "plan_application_owner_1", "plan_application_owner_2", "asset", "public_facing_application",
            "enrichment_run_id");

    private final JdbcTemplate jdbc;

    public ReportFindingRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Impact(long previous, long closures, long additions, long reopened, long ambiguous,
                         long identityConflicts, Integer firstConflictRow) {}

    public Impact impact(ReportType type, UUID batch) {
        return impact(type, batch, List.of());
    }

    /** A reused scanner ID may indicate a transfer. Surface it for review without changing the key. */
    public Impact impact(ReportType type, UUID batch, List<UUID> partialIds) {
        String descriptor = type == ReportType.appsec_findings_pt ? "title" : "targets";
        String stage = type.name() + "_stage";
        String identity = type.getStageIdentityColumn();
        String partials = "";
        if (!partialIds.isEmpty()) {
            // Include overridden part rows when checking identity consistency, but count
            // only the final merged batch for additions, closures and ambiguous rows.
            String marks = String.join(",", Collections.nCopies(partialIds.size(), "?"));
            partials = " union all select " + identity + ", " + descriptor
                    + ", null::integer from " + stage + " where batch_id in (" + marks + ")";
        }
        String sql = """
                with staged (identity,description,merged_row) as (
                    select %s, %s, source_row_number from %s where batch_id=? %s
                ), incoming as (
                    select identity, count(merged_row) n, min(merged_row) first_row,
                           min(description) description, %s as differing_parts
                    from staged group by identity having count(merged_row)>0
                ), compared as (
                    select f.id, f.lifecycle_state, i.identity, i.n, i.first_row,
                           i.n=1 and i.identity is not null and
                           (i.differing_parts or (nullif(trim(f.%s),'') is not null
                              and lower(trim(f.%s)) is distinct from lower(trim(i.description)))) as conflicted
                    from %s f full join incoming i on f.%s=i.identity
                )
                select count(*) filter(where lifecycle_state='OPEN'),
                       count(*) filter(where lifecycle_state='OPEN' and n is null),
                       count(*) filter(where id is null and identity is not null and n=1),
                       count(*) filter(where lifecycle_state='CLOSED' and n=1),
                       coalesce(sum(n) filter(where n>1 or identity is null),0),
                       count(*) filter(where conflicted),min(first_row) filter(where conflicted)
                from compared
                """.formatted(identity, descriptor, stage, partials, partialIds.isEmpty() ? "false"
                        : "min(lower(trim(coalesce(description,'')))) <> max(lower(trim(coalesce(description,''))))",
                        descriptor, descriptor, findingTable(type), type.getIdentityColumn());
        return jdbc.queryForObject(sql, (rs,n) -> new Impact(rs.getLong(1), rs.getLong(2), rs.getLong(3),
                rs.getLong(4), rs.getLong(5), rs.getLong(6), rs.getObject(7, Integer.class)), prepend(batch, partialIds));
    }

    public List<com.company.vapt.finding.dto.response.FindingHistoryItemDto> mappingHistory(String section,UUID finding) {
        return jdbc.query("""
            select j.id,e.event,e.changed_at,e.actor,e.previous->>'owner_email',e.current_map->>'owner_email'
            from cmdb_mapping_delta d join cmdb_refresh j on j.id=d.job_id
            cross join lateral (values
              ('CMDB_UPDATED',j.finished_at,j.actor,d.before_values,d.after_values),
              ('CMDB_RESTORED',j.reversed_at,j.undo_actor,d.after_values,d.before_values)
            ) e(event,changed_at,actor,previous,current_map)
            where d.section=? and d.finding_id=? and e.changed_at is not null
            """,(rs,n)->new com.company.vapt.finding.dto.response.FindingHistoryItemDto(
                    "MAPPING",rs.getString(2),rs.getString(4),"CMDB update #"+rs.getLong(1)
                    +(java.util.Objects.equals(rs.getString(5),rs.getString(6))?"":" · owner "+rs.getString(5)+" → "+rs.getString(6)),
                    null,rs.getTimestamp(3).toInstant(),null),section,finding);
    }

    public long countCurrentOpen(ReportType type) {
        return jdbc.queryForObject("select count(*) from " + findingTable(type) + " where lifecycle_state='OPEN'", Long.class);
    }

    public List<String> findMappedOwnerEmails(ReportType type, UUID batchId) {
        String sql = "select distinct lower(trim(v.email)) from " + findingTable(type) + " f "
                + "join " + type.name() + "_batch_presence_all p on p.finding_id=f.id "
                + "cross join lateral (values (f.owner_email),(f.cm5),(f.cm6)) v(email) "
                + "where p.batch_id=? and p.classification not in ('MISSING_FROM_COMPLETE_SNAPSHOT','RESOLVED') "
                + "and position('@' in v.email)>1 order by 1";
        return jdbc.queryForList(sql, String.class, batchId);
    }

    /** Finds only open findings visible to this actor in the requested remediation group. */
    public List<UUID> findCurrentFindingIdsForRemediationGroup(ReportType type, String appTag, String riskRating,
            String ip, String application, boolean admin, Long userId) {
        String sql = "select f.id from " + findingTable(type) + " f where f.lifecycle_state='OPEN' "
                + "and lower(f.app_tag)=lower(?) and (? is null or lower(f.risk_rating)=lower(?)) "
                + "and (? is null or lower(f.ip_address)=lower(?)) "
                + "and (? is null or lower(f.application_name)=lower(?)) "
                + "and (?=true or " + FindingScope.predicate("f","?","?") + ") "
                + "order by f.id";
        return jdbc.query(sql, (rs, row) -> rs.getObject(1, UUID.class), appTag, riskRating, riskRating,
                ip, ip, application, application, admin, userId, userId);
    }

    /** Holds a short row lock across a check-then-write workflow for one finding. */
    public boolean lockFinding(ReportType type, UUID findingId) {
        return !jdbc.query("select id from " + findingTable(type) + " where id=? for update",
                (rs, row) -> rs.getObject(1, UUID.class), findingId).isEmpty();
    }

    /** Locks groups in UUID order to keep concurrent bulk operations from deadlocking. */
    public void lockFindings(ReportType type, Collection<UUID> findingIds) {
        List<UUID> ordered = findingIds.stream().distinct().sorted().toList();
        for (int from = 0; from < ordered.size(); from += 1000) {
            List<UUID> chunk = ordered.subList(from, Math.min(ordered.size(), from + 1000));
            String marks = String.join(",", Collections.nCopies(chunk.size(), "?"));
            jdbc.query("select id from " + findingTable(type) + " where id in (" + marks + ") order by id for update",
                    rs -> { }, chunk.toArray());
        }
    }


    public List<Finding> findByIdentityIn(ReportType type, Collection<String> identities) {
        if (identities.isEmpty()) return List.of();
        String col = type.getIdentityColumn();
        String marks = String.join(",", Collections.nCopies(identities.size(), "?"));
        return jdbc.query("select * from " + findingTable(type) + " where " + col + " in (" + marks + ")",
                (rs,n) -> map(rs,type), identities.toArray());
    }


    /** Upserts current values, the batch-presence row, and tracked field deltas atomically. */
    public Finding applyBatch(ReportType type, UUID batchId, Finding finding,
            FindingSnapshotValues snapshot, String classification, UUID enrichmentRunId) {
        applyBatch(type, batchId, List.of(new BatchWrite(finding, snapshot, classification, enrichmentRunId)));
        return finding;
    }

    /** Applies one bounded reconciliation chunk with set-based reads and JDBC batch writes. */
    public void applyBatch(ReportType type, UUID batchId, List<BatchWrite> writes) {
        applyBatch(type,batchId,writes,"");
    }

    public void applyBatch(ReportType type, UUID batchId, List<BatchWrite> writes, String prefix) {
        if (writes.isEmpty()) return;
        String table = prefix + findingTable(type);
        List<UUID> ids = writes.stream().map(write -> write.finding().getId()).distinct().toList();
        String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<UUID, Map<String,Object>> beforeById = new HashMap<>();
        jdbc.query("select id," + String.join(",", TRACKED_FIELDS) + " from " + table + " where id in (" + marks + ")", rs -> {
            Map<String,Object> before = new LinkedHashMap<>();
            for (String field : TRACKED_FIELDS) before.put(field, rs.getObject(field));
            beforeById.put(rs.getObject("id", UUID.class), before);
        }, ids.toArray());
        List<Object[]> inserts = new ArrayList<>(), updates = new ArrayList<>(), changes = new ArrayList<>();
        String identityColumn = type.getIdentityColumn();
        String updateSql = updateSql(table);
        Instant now = Instant.now();
        for (BatchWrite write : writes) {
            Finding finding = write.finding();
            FindingSnapshotValues snapshot = write.snapshot();
            Map<String,Object> values = values(snapshot);
            values.put("enrichment_run_id", write.enrichmentRunId());
            Map<String,Object> before = beforeById.get(finding.getId());
            if (before == null) {
                List<Object> args = new ArrayList<>();
                args.add(finding.getId()); args.add(finding.getSourceUid());
                for (String field : TRACKED_FIELDS) args.add(values.get(field));
                args.add(finding.getLifecycleState()); args.add(batchId); args.add(batchId);
                args.add(null); args.add(0); args.add(batchId); args.add(Timestamp.from(finding.getCreatedAt()));
                args.add(Timestamp.from(now)); args.add(timestamp(finding.getClosedAt())); args.add(finding.getClosedByUserId()); args.add(finding.getClosedReason());
                inserts.add(args.toArray());
            } else {
                List<Object> args = new ArrayList<>();
                for (String field : TRACKED_FIELDS) args.add(values.get(field));
                args.add(batchId); args.add(batchId); args.add(finding.getLifecycleState());
                args.add(timestamp(finding.getClosedAt())); args.add(finding.getClosedByUserId()); args.add(finding.getClosedReason());
                args.add(finding.getLifecycleState()); args.add(finding.getLifecycleState()); args.add(batchId);
                args.add(finding.getLifecycleState()); args.add(Timestamp.from(now)); args.add(finding.getId());
                for (String field : TRACKED_FIELDS) {
                    Object oldValue = before.get(field), newValue = values.get(field);
                    if (!Objects.equals(string(oldValue), string(newValue))) {
                        changes.add(new Object[]{UUID.randomUUID(), finding.getId(), batchId, field, string(oldValue), string(newValue)});
                    }
                }
                updates.add(args.toArray());
            }
        }
        if (!inserts.isEmpty()) {
            List<String> columns = new ArrayList<>(List.of("id", identityColumn));
            columns.addAll(TRACKED_FIELDS);
            columns.addAll(List.of("lifecycle_state", "first_seen_batch_id", "last_seen_batch_id", "closed_batch_id", "reopen_count", "enrichment_batch_id", "created_at", "updated_at", "closed_at", "closed_by_user_id", "closed_reason"));
            jdbc.batchUpdate("insert into " + table + " (" + String.join(",", columns) + ") values (" + String.join(",", Collections.nCopies(columns.size(), "?")) + ")", inserts);
        }
        if (!updates.isEmpty()) jdbc.batchUpdate(updateSql, updates);
        if (!changes.isEmpty()) jdbc.batchUpdate("insert into " + prefix + type.name() + "_finding_change (id,finding_id,batch_id,field_name,old_value,new_value) values (?,?,?,?,?,?)", changes);
        Map<UUID,String> presence = new LinkedHashMap<>();
        for (BatchWrite write : writes) presence.putIfAbsent(write.finding().getId(), write.classification());
        String presenceTable = prefix + type.name() + "_batch_presence";
        Set<UUID> alreadyPresent = new HashSet<>(jdbc.query("select finding_id from " + presenceTable + " where batch_id=? and finding_id in (" + marks + ")",
                (rs,n) -> rs.getObject(1, UUID.class), prepend(batchId, ids)));
        List<Object[]> newPresence = presence.entrySet().stream().filter(entry -> !alreadyPresent.contains(entry.getKey()))
                .map(entry -> new Object[]{entry.getKey(), batchId, entry.getValue()}).toList();
        if (!newPresence.isEmpty()) jdbc.batchUpdate("insert into " + presenceTable + " (finding_id,batch_id,classification) values (?,?,?)", newPresence);
    }

    /** Inserts a first-report baseline without querying for prior findings or field deltas. */
    public void insertBaselineBatch(ReportType type, UUID batchId, List<BatchWrite> writes) {
        if (writes.isEmpty()) return;
        String table = "candidate_" + findingTable(type);
        String identityColumn = type.getIdentityColumn();
        List<String> columns = new ArrayList<>(List.of("id", identityColumn));
        columns.addAll(TRACKED_FIELDS);
        columns.addAll(List.of("lifecycle_state", "first_seen_batch_id", "last_seen_batch_id", "closed_batch_id",
                "reopen_count", "enrichment_batch_id", "created_at", "updated_at", "closed_at",
                "closed_by_user_id", "closed_reason"));
        List<Object[]> inserts = new ArrayList<>(writes.size());
        List<Object[]> presence = new ArrayList<>(writes.size());
        Instant now = Instant.now();
        for (BatchWrite write : writes) {
            Finding finding = write.finding();
            Map<String,Object> values = values(write.snapshot());
            values.put("enrichment_run_id", write.enrichmentRunId());
            List<Object> args = new ArrayList<>(columns.size());
            args.add(finding.getId());
            args.add(finding.getSourceUid());
            for (String field : TRACKED_FIELDS) args.add(values.get(field));
            args.add("OPEN"); args.add(batchId); args.add(batchId); args.add(null); args.add(0);
            args.add(batchId); args.add(Timestamp.from(finding.getCreatedAt())); args.add(Timestamp.from(now));
            args.add(null); args.add(null); args.add(null);
            inserts.add(args.toArray());
            presence.add(new Object[]{finding.getId(), batchId, write.classification()});
        }
        // The candidate and its presence rows share the checkpoint transaction.
        PostgresBulkCopy.write(jdbc,table+" ("+String.join(",",columns)+")",inserts,java.util.function.Function.identity());
        PostgresBulkCopy.write(jdbc,"candidate_"+type.name()+"_batch_presence (finding_id,batch_id,classification)",
                presence,java.util.function.Function.identity());
    }

    private static String updateSql(String table) {
        List<String> sets = new ArrayList<>();
        for (String field : TRACKED_FIELDS) sets.add(field + "=?");
        sets.add("last_seen_batch_id=?"); sets.add("enrichment_batch_id=?"); sets.add("lifecycle_state=?");
        sets.add("closed_at=?"); sets.add("closed_by_user_id=?"); sets.add("closed_reason=?");
        sets.add("closed_batch_id=case when lifecycle_state='CLOSED' and ?='OPEN' then null when ?='CLOSED' then ? else closed_batch_id end");
        sets.add("reopen_count=case when lifecycle_state='CLOSED' and ?='OPEN' then reopen_count+1 else reopen_count end");
        sets.add("updated_at=?");
        return "update " + table + " set " + String.join(",", sets) + " where id=?";
    }

    private static Object[] prepend(UUID batchId, List<UUID> ids) {
        Object[] args = new Object[ids.size()+1]; args[0]=batchId;
        for(int i=0;i<ids.size();i++)args[i+1]=ids.get(i);
        return args;
    }

    public record BatchWrite(Finding finding, FindingSnapshotValues snapshot, String classification, UUID enrichmentRunId) { }
    public record Presence(UUID findingId, String classification) { }

    public List<Finding> findOpenMissingFromBatch(ReportType type, UUID batchId, UUID afterId, int limit) {
        // The observation phase stamped every unambiguous match. Probe V14's staging
        // index only for the unstamped remainder, including duplicate source UIDs.
        // Bound the ID set before reading any lifecycle or application attributes.
        String table = "candidate_" + findingTable(type);
        String sql = "with missing as materialized (select c.id from " + table + " c "
                + "where c.lifecycle_state='OPEN' and c.last_seen_batch_id is distinct from ? "
                + (afterId == null ? "" : "and c.id>? ")
                + "and (select 1 from " + type.name() + "_stage st where st.batch_id=? and st."
                + type.getStageIdentityColumn() + "=c." + type.getIdentityColumn() + " limit 1) is null "
                + "order by c.id limit ?) "
                + "select f.id,f." + type.getIdentityColumn() + ",f.created_at,f.updated_at,f.lifecycle_state,"
                + "f.closed_at,f.closed_by_user_id,f.closed_reason,f.ip_address,f.application_name,f.app_tag "
                + "from missing m join " + table + " f on f.id=m.id order by m.id";
        Object[] args = afterId == null ? new Object[]{batchId,batchId,limit} : new Object[]{batchId,afterId,batchId,limit};
        return jdbc.query(sql, (rs,n)->map(rs,type), args);
    }

    public void recordPresence(ReportType type, UUID findingId, UUID batchId, String classification) {
        recordPresence(type, batchId, List.of(new Presence(findingId, classification)));
    }

    public void recordPresence(ReportType type, UUID batchId, List<Presence> presences) {
        if (presences.isEmpty()) return;
        String table = "candidate_" + type.name() + "_batch_presence";
        List<UUID> ids = presences.stream().map(Presence::findingId).distinct().toList();
        String marks = String.join(",", Collections.nCopies(ids.size(), "?"));
        Set<UUID> existing = new HashSet<>(jdbc.query("select finding_id from " + table
                + " where batch_id=? and finding_id in (" + marks + ")", (rs,n)->rs.getObject(1,UUID.class), prepend(batchId,ids)));
        List<Object[]> insert = presences.stream().filter(presence -> !existing.contains(presence.findingId()))
                .map(presence -> new Object[]{presence.findingId(), batchId, presence.classification()}).toList();
        if (!insert.isEmpty()) jdbc.batchUpdate("insert into " + table + " (finding_id,batch_id,classification) values (?,?,?)", insert);
    }

    public void updateLifecycle(ReportType type, Finding finding, UUID batchId) {
        jdbc.update("update " + findingTable(type) + " set lifecycle_state=?,closed_batch_id=?,closed_at=?,closed_by_user_id=?,closed_reason=?,updated_at=?,reopen_count=case when lifecycle_state='CLOSED' and ?='OPEN' then reopen_count+1 else reopen_count end where id=?",
                finding.getLifecycleState(), "CLOSED".equals(finding.getLifecycleState()) ? batchId : null,
                timestamp(finding.getClosedAt()), finding.getClosedByUserId(), finding.getClosedReason(),
                Timestamp.from(finding.getUpdatedAt()), finding.getLifecycleState(), finding.getId());
    }

    public void updateLifecycleBatch(ReportType type, Collection<Finding> findings, UUID batchId) {
        if (findings == null || findings.isEmpty()) return;
        String sql = "update candidate_" + findingTable(type)
                + " set lifecycle_state=?,closed_batch_id=?,closed_at=?,closed_by_user_id=?,closed_reason=?,updated_at=?,"
                + "reopen_count=case when lifecycle_state='CLOSED' and ?='OPEN' then reopen_count+1 else reopen_count end where id=?";
        int batchSize=Math.min(500,findings.size());
        jdbc.batchUpdate(sql,findings,batchSize,(ps,finding)->{
            String state=finding.getLifecycleState();
            ps.setString(1,state);
            ps.setObject(2,"CLOSED".equals(state)?batchId:null);
            ps.setTimestamp(3,timestamp(finding.getClosedAt()));
            ps.setString(4,finding.getClosedByUserId());
            ps.setString(5,finding.getClosedReason());
            ps.setTimestamp(6,Timestamp.from(finding.getUpdatedAt()));
            ps.setString(7,state);
            ps.setObject(8,finding.getId());
        });
    }

    public boolean existsCurrentContext(ReportType type,String ip,String application,String tag,boolean admin,Long userId) {
        String sql="select count(*) from "+findingTable(type)+" f where lower(f.ip_address)=lower(?) and lower(f.application_name)=lower(?) and lower(f.app_tag)=lower(?) and (?=true or " + FindingScope.predicate("f","?","?") + ")";
        return jdbc.queryForObject(sql,Long.class,ip,application,tag,admin,userId,userId)>0;
    }

    public Optional<UUID> latestMissingBatch(ReportType type,UUID findingId) {
        return jdbc.query("select p.batch_id from "+type.name()+"_batch_presence_all p join import_"+type.name()+"_batch b on b.id=p.batch_id where p.finding_id=? and p.classification='MISSING_FROM_COMPLETE_SNAPSHOT' order by coalesce(b.completed_at,b.created_at) desc,p.batch_id desc limit 1",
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

    private static Map<String,Object> values(FindingSnapshotValues s) {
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
            Map<String,String> source = SOURCE_JSON.readValue(s.sourceValues(), SOURCE_TYPE);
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
