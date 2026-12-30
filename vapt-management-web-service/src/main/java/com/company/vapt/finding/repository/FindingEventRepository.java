package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingEvent;
import com.company.vapt.finding.domain.FindingEventType;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.entity.ReportSection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Lifecycle events in the independent report reconciliation tables. */
@Repository
public class FindingEventRepository {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final ImportBatchRepository batches;
    public FindingEventRepository(JdbcTemplate jdbc, NamedParameterJdbcTemplate named, ImportBatchRepository batches) {
        this.jdbc=jdbc; this.named=named; this.batches=batches;
    }

    public FindingEvent save(FindingEvent event) {
        saveAll(List.of(event));
        return event;
    }
    public List<FindingEvent> saveAll(Collection<FindingEvent> events) {
        return saveAll(events,false);
    }
    public List<FindingEvent> saveAll(Collection<FindingEvent> events, boolean candidate) {
        java.util.Map<String, List<Object[]>> byTable = new java.util.LinkedHashMap<>();
        for (FindingEvent event : events) {
            String table = (candidate ? "candidate_" : "") + table(event.getFinding().getReportSection().getId());
            byTable.computeIfAbsent(table, ignored -> new ArrayList<>()).add(new Object[]{
                    event.getId(), event.getFinding().getId(), event.getImportBatch().getId(),
                    FindingEventType.fromStorage(event.getEventType()).name(), Timestamp.from(event.getOccurredAt()),
                    event.getActorUserId(), event.getDetails(), null, null});
        }
        String columns=" (id,finding_id,batch_id,event_type,occurred_at,actor_user_id,details,old_state,new_state)";
        byTable.forEach((table,rows)->{
            if(candidate && rows.size()>=100)
                com.company.vapt.common.database.PostgresBulkCopy.write(jdbc,table+columns,rows,java.util.function.Function.identity());
            else jdbc.batchUpdate("insert into "+table+columns+" values (?,?,?,?,?,?,?,?,?)",rows);
        });
        return List.copyOf(events);
    }

    public List<FindingEvent> findByFindingIdOrderByOccurredAtAsc(UUID findingId) {
        List<FindingEvent> all=new ArrayList<>();
        for(ReportType type:ReportType.values()) all.addAll(query(type,"select * from "+readTable(type)+" where finding_id=? order by occurred_at asc",findingId));
        return all;
    }
    public long countByImportBatchId(UUID batchId) {
        var batch=batches.findById(batchId).orElse(null); if(batch==null)return 0;
        return jdbc.queryForObject("select count(*) from "+readTable(batch.getReportSection().getId())+" where batch_id=?",Long.class,batchId);
    }
    public List<FindingEvent> findByFindingIdInAndEventTypeIn(Collection<UUID> findingIds,Collection<String> types) {
        if(findingIds.isEmpty()||types.isEmpty())return List.of();
        List<FindingEvent> all=new ArrayList<>();
        for(ReportType type:ReportType.values()) {
            MapSqlParameterSource p=new MapSqlParameterSource().addValue("ids",findingIds).addValue("types",types);
            all.addAll(named.query("select * from "+readTable(type)+" where finding_id in (:ids) and event_type in (:types)",p,(rs,n)->map(rs,type)));
        }
        return all;
    }
    public List<FindingEvent> findByFindingIdAndEventTypeOrderByOccurredAtDesc(UUID findingId,String eventType) {
        List<FindingEvent> all=new ArrayList<>();
        for(ReportType type:ReportType.values())all.addAll(query(type,"select * from "+readTable(type)+" where finding_id=? and event_type=? order by occurred_at desc",findingId,eventType));
        return all.stream().sorted(java.util.Comparator.comparing(FindingEvent::getOccurredAt).reversed()).toList();
    }

    private List<FindingEvent> query(ReportType type,String sql,Object... args){return jdbc.query(sql,(rs,n)->map(rs,type),args);}
    private FindingEvent map(ResultSet rs,ReportType type)throws SQLException {
        UUID findingId=rs.getObject("finding_id",UUID.class),batchId=rs.getObject("batch_id",UUID.class);
        ReconciliationType rt=type==ReportType.appsec_findings_pt?ReconciliationType.FINDING_ID_BASED:ReconciliationType.UID_BASED;
        ReportSection section=new ReportSection(type.name(),type.name(),null,rt,true);
        Finding finding=new Finding(findingId,section,"",Instant.EPOCH);
        var batch=batches.findById(batchId).orElse(null);
        Timestamp time=rs.getTimestamp("occurred_at");
        return FindingEvent.restore(rs.getObject("id",UUID.class),finding,batch,FindingEventType.fromStorage(rs.getString("event_type")).name(),
                time==null?Instant.EPOCH:time.toInstant(),rs.getString("actor_user_id"),rs.getString("details"));
    }
    private static String table(String reportType){return ReportType.valueOf(reportType).name()+"_reconciliation";}
    private static String table(ReportType type){return type.name()+"_reconciliation";}
    private static String readTable(ReportType type){return type.name()+"_reconciliation_all";}
    private static String readTable(String reportType){return ReportType.valueOf(reportType).name()+"_reconciliation_all";}
}
