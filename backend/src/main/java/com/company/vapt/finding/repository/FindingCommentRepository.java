package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingComment;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.entity.ReportSection;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.*;

/** Report-isolated JDBC persistence for comments. */
@Repository
public class FindingCommentRepository {
    private final JdbcTemplate jdbc;
    private final EntityManager em;
    public FindingCommentRepository(JdbcTemplate jdbc, EntityManager em) { this.jdbc=jdbc; this.em=em; }

    public FindingComment save(FindingComment c) {
        ReportType t=ReportType.valueOf(c.getReportSection().getId()); String table=table(t);
        int updated=jdbc.update("update "+table+" set finding_id=?,ip_address=?,application_name=?,app_tag=?,comment_text=?,actor_user_id=?,created_at=?,updated_at=?,deleted=? where id=?",
                c.getFinding()==null?null:c.getFinding().getId(),c.getIpAddress(),c.getApplicationName(),c.getAppTag(),c.getCommentText(),c.getActorUserId(),Timestamp.from(c.getCreatedAt()),c.getUpdatedAt()==null?null:Timestamp.from(c.getUpdatedAt()),c.isDeleted(),c.getId());
        if(updated==0) jdbc.update("insert into "+table+" (id,finding_id,ip_address,application_name,app_tag,comment_text,actor_user_id,created_at,updated_at,deleted) values (?,?,?,?,?,?,?,?,?,?)",
                c.getId(),c.getFinding()==null?null:c.getFinding().getId(),c.getIpAddress(),c.getApplicationName(),c.getAppTag(),c.getCommentText(),c.getActorUserId(),Timestamp.from(c.getCreatedAt()),c.getUpdatedAt()==null?null:Timestamp.from(c.getUpdatedAt()),c.isDeleted());
        return c;
    }
    public Optional<FindingComment> findById(UUID id) { for(ReportType t:ReportType.values()){var r=jdbc.query("select * from "+table(t)+" where id=?",(rs,n)->map(rs,t),id);if(!r.isEmpty())return Optional.of(r.getFirst());}return Optional.empty(); }
    public Page<FindingComment> findByFindingIdOrderByCreatedAtDesc(UUID id,Pageable p){return findingPage(id,false,p);}
    public Page<FindingComment> findByFindingIdAndDeletedFalseOrderByCreatedAtDesc(UUID id,Pageable p){return findingPage(id,true,p);}
    private Page<FindingComment> findingPage(UUID id,boolean active,Pageable p){List<FindingComment> all=new ArrayList<>();for(ReportType t:ReportType.values())all.addAll(jdbc.query("select * from "+table(t)+" where finding_id=? "+(active?"and deleted=false ":"")+"order by created_at desc limit ? offset ?",(rs,n)->map(rs,t),id,p.getPageSize(),p.getOffset()));long count=0;for(ReportType t:ReportType.values())count+=jdbc.queryForObject("select count(*) from "+table(t)+" where finding_id=? "+(active?"and deleted=false":""),Long.class,id);return new PageImpl<>(all,p,count);}
    public List<FindingComment> findLatestActiveByFindingIds(String section,Collection<UUID> ids){if(ids.isEmpty())return List.of();ReportType t=ReportType.valueOf(section);String marks=String.join(",",Collections.nCopies(ids.size(),"?"));return jdbc.query("select c.* from "+table(t)+" c where c.deleted=false and c.finding_id in ("+marks+") and not exists(select 1 from "+table(t)+" n where n.deleted=false and n.finding_id=c.finding_id and (n.created_at>c.created_at or (n.created_at=c.created_at and n.id>c.id)))",(rs,n)->map(rs,t),ids.toArray());}
    public Page<FindingComment> findByReportTypeAndIpAddressIgnoreCaseAndApplicationNameIgnoreCaseAndAppTagIgnoreCaseOrderByCreatedAtDesc(String section,String ip,String app,String tag,Pageable p){ReportType t=ReportType.valueOf(section);return page(t,"select * from "+table(t)+" where lower(ip_address)=lower(?) and lower(application_name)=lower(?) and lower(app_tag)=lower(?) order by created_at desc",new Object[]{ip,app,tag},p);}
    public Page<FindingComment> findCurrentAuthorized(String section,boolean admin,Long userId,Pageable p){return authorized(section,admin,userId,null,null,null,p);}
    public Page<FindingComment> findCurrentAuthorizedFiltered(String section,boolean admin,Long userId,String ip,String app,String tag,Pageable p){return authorized(section,admin,userId,ip,app,tag,p);}
    private Page<FindingComment> authorized(String section,boolean admin,Long userId,String ip,String app,String tag,Pageable p){ReportType t=ReportType.valueOf(section);String sql="select c.* from "+table(t)+" c where c.deleted=false and exists(select 1 from "+t.name()+"_finding f where f.id=c.finding_id and (cast(? as varchar) is null or lower(c.ip_address)=lower(?)) and (cast(? as varchar) is null or lower(c.application_name)=lower(?)) and (cast(? as varchar) is null or lower(c.app_tag)=lower(?)) and (?=true or exists(select 1 from user_scope s where s.user_id=? and ((s.ip_address is not null and lower(s.ip_address)=lower(f.ip_address)) or (s.application_name is not null and lower(s.application_name)=lower(f.application_name)))) or (f.owner_email is not null and lower(trim(f.owner_email))=(select lower(trim(u.email)) from app_user u where u.id=?)))) order by c.created_at desc";Object[] args={ip,ip,app,app,tag,tag,admin,userId,userId};return page(t,sql,args,p);}
    private Page<FindingComment> page(ReportType t,String sql,Object[] args,Pageable p){List<Object> all=new ArrayList<>(Arrays.asList(args));all.add(p.getPageSize());all.add(p.getOffset());List<FindingComment> content=jdbc.query(sql+" limit ? offset ?",(rs,n)->map(rs,t),all.toArray());String countSql="select count(*) from ("+sql.replaceFirst("order by c\\.created_at desc$","").replace("select c.*","select c.id")+") q";long count=jdbc.queryForObject(countSql,Long.class,args);return new PageImpl<>(content,p,count);}
    private FindingComment map(java.sql.ResultSet rs,ReportType t)throws java.sql.SQLException{UUID fid=rs.getObject("finding_id",UUID.class);Finding f=fid==null?null:em.find(Finding.class,fid);ReportSection s=new ReportSection(t.name(),t.getDisplayName(),t.getDescription(),t.getReconciliationType(),true);var c=new FindingComment(rs.getObject("id",UUID.class),s,f,rs.getString("ip_address"),rs.getString("application_name"),rs.getString("app_tag"),rs.getString("comment_text"),rs.getString("actor_user_id"),rs.getTimestamp("created_at").toInstant());if(rs.getTimestamp("updated_at")!=null)c.updateText(c.getCommentText(),rs.getTimestamp("updated_at").toInstant());if(rs.getBoolean("deleted"))c.softDelete(rs.getTimestamp("updated_at")==null?c.getCreatedAt():rs.getTimestamp("updated_at").toInstant());return c;}
    private static String table(ReportType t){return t.name()+"_comment";}
}
