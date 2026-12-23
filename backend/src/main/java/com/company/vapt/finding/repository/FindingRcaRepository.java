package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingEvent;
import com.company.vapt.finding.entity.FindingRca;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.entity.ReportSection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Manager RCA submissions stored independently for each report family. */
@Repository
public class FindingRcaRepository {
    private final JdbcTemplate jdbc;
    private final ImportBatchRepository batches;

    public FindingRcaRepository(JdbcTemplate jdbc, ImportBatchRepository batches) { this.jdbc=jdbc; this.batches=batches; }

    public FindingRca save(FindingRca rca) {
        ReportType type=ReportType.valueOf(rca.getFinding().getReportSection().getId());
        String table=type.name()+"_rca";
        int updated=jdbc.update("update "+table+" set narrative=?,status=?,submitted_by_user_id=?,submitted_at=?,reviewed_by_user_id=?,reviewed_at=?,review_note=? where id=?",
                rca.getNarrative(),rca.getStatus(),rca.getSubmittedByUserId(),Timestamp.from(rca.getSubmittedAt()),rca.getReviewedByUserId(),
                timestamp(rca.getReviewedAt()),rca.getReviewNote(),rca.getId());
        if(updated==0)jdbc.update("insert into "+table+" (id,finding_id,reopen_event_id,narrative,status,submitted_by_user_id,submitted_at,reviewed_by_user_id,reviewed_at,review_note) values (?,?,?,?,?,?,?,?,?,?)",
                rca.getId(),rca.getFinding().getId(),rca.getReopenEvent().getId(),rca.getNarrative(),rca.getStatus(),rca.getSubmittedByUserId(),
                Timestamp.from(rca.getSubmittedAt()),rca.getReviewedByUserId(),timestamp(rca.getReviewedAt()),rca.getReviewNote());
        return rca;
    }

    /** A review can be applied once only, even when two admins submit at the same time. */
    public boolean reviewIfPending(FindingRca rca) {
        ReportType type = ReportType.valueOf(rca.getFinding().getReportSection().getId());
        int updated = jdbc.update("update " + type.name() + "_rca set status=?,reviewed_by_user_id=?,reviewed_at=?,review_note=? where id=? and status='PENDING'",
                rca.getStatus(), rca.getReviewedByUserId(), timestamp(rca.getReviewedAt()), rca.getReviewNote(), rca.getId());
        return updated == 1;
    }

    public List<FindingRca> findByFindingIdOrderBySubmittedAtDesc(UUID findingId) {
        List<FindingRca> results=new ArrayList<>();
        for(ReportType type:ReportType.values())results.addAll(query(type," where r.finding_id=? order by r.submitted_at desc",findingId));
        return results.stream().sorted(java.util.Comparator.comparing(FindingRca::getSubmittedAt).reversed()).toList();
    }

    public boolean existsByReopenEventId(UUID eventId) {
        for(ReportType type:ReportType.values())if(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from "+type.name()+"_rca where reopen_event_id=?)",Boolean.class,eventId)))return true;
        return false;
    }

    public Optional<FindingRca> findById(UUID id) {
        for(ReportType type:ReportType.values()){
            List<FindingRca> values=query(type," where r.id=?",id);
            if(!values.isEmpty())return Optional.of(values.getFirst());
        }
        return Optional.empty();
    }

    private List<FindingRca> query(ReportType type,String filter,Object arg){
        String prefix=type.name();
        String sql="select r.*,f.uid,f.record_id,f.lifecycle_state,f.created_at finding_created_at,f.updated_at finding_updated_at,"
                +"f.closed_at,f.closed_by_user_id,f.closed_reason,e.event_type,e.occurred_at event_at,e.actor_user_id event_actor,e.details event_details,e.batch_id event_batch_id "
                +"from "+prefix+"_rca r join "+prefix+"_finding f on f.id=r.finding_id join "+prefix+"_reconciliation_all e on e.id=r.reopen_event_id"+filter;
        return jdbc.query(sql,(rs,n)->map(rs,type),arg);
    }

    private FindingRca map(ResultSet rs,ReportType type)throws SQLException{
        ReportSection section=new ReportSection(type.name(),type.getDisplayName(),type.getDescription(),type.getReconciliationType(),true);
        String identity=rs.getString(type.getIdentityColumn());
        Finding finding=new Finding(rs.getObject("finding_id",UUID.class),section,identity,instant(rs,"finding_created_at"));
        finding.restoreLifecycle(rs.getString("lifecycle_state"),instant(rs,"finding_updated_at"),instant(rs,"closed_at"),rs.getString("closed_by_user_id"),rs.getString("closed_reason"));
        var batch=batches.findById(rs.getObject("event_batch_id",UUID.class)).orElse(null);
        FindingEvent event=FindingEvent.restore(rs.getObject("reopen_event_id",UUID.class),finding,batch,
                rs.getString("event_type"),instant(rs,"event_at"),rs.getString("event_actor"),rs.getString("event_details"));
        return FindingRca.restore(rs.getObject("id",UUID.class),finding,event,rs.getString("narrative"),rs.getString("status"),
                rs.getString("submitted_by_user_id"),instant(rs,"submitted_at"),rs.getString("reviewed_by_user_id"),instant(rs,"reviewed_at"),rs.getString("review_note"));
    }

    private static Timestamp timestamp(java.time.Instant value){return value==null?null:Timestamp.from(value);}
    private static java.time.Instant instant(ResultSet rs,String column)throws SQLException{Timestamp value=rs.getTimestamp(column);return value==null?null:value.toInstant();}
}
