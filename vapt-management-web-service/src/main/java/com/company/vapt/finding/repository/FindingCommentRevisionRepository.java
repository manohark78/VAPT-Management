package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.FindingCommentRevision;
import com.company.vapt.report.domain.ReportType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.*;

@Repository
public class FindingCommentRevisionRepository {
    private final JdbcTemplate jdbc; private final FindingCommentRepository comments;
    public FindingCommentRevisionRepository(JdbcTemplate jdbc,FindingCommentRepository comments){this.jdbc=jdbc;this.comments=comments;}
    public FindingCommentRevision save(FindingCommentRevision r){ReportType t=ReportType.valueOf(r.getComment().getReportSection().getId());jdbc.update("insert into "+table(t)+" (id,comment_id,revision_number,event_type,revision_text,actor_user_id,created_at) values (?,?,?,?,?,?,?)",r.getId(),r.getComment().getId(),r.getRevisionNumber(),r.getEventType(),r.getText(),r.getActorUserId(),Timestamp.from(r.getCreatedAt()));return r;}
    public List<FindingCommentRevision> findByCommentIdOrderByRevisionNumberAsc(UUID id){var comment=comments.findById(id).orElse(null);if(comment==null)return List.of();ReportType t=ReportType.valueOf(comment.getReportSection().getId());return jdbc.query("select * from "+table(t)+" where comment_id=? order by revision_number",(rs,n)->FindingCommentRevision.restore(rs.getObject("id",UUID.class),comment,rs.getInt("revision_number"),rs.getString("event_type"),rs.getString("revision_text"),rs.getString("actor_user_id"),rs.getTimestamp("created_at").toInstant()),id);}
    public long countByCommentId(UUID id){var comment=comments.findById(id).orElse(null);return comment==null?0:jdbc.queryForObject("select count(*) from "+table(ReportType.valueOf(comment.getReportSection().getId()))+" where comment_id=?",Long.class,id);}
    private static String table(ReportType t){return t.name()+"_comment_revision";}
}
