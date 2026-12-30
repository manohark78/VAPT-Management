package com.company.vapt.finding.repository;

import com.company.vapt.user.service.FindingScope;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingRemediationAction;
import com.company.vapt.report.domain.ReportType;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Date;
import java.sql.Timestamp;
import java.util.*;

/** Per-report remediation action persistence and current-state summaries. */
@Repository
public class FindingRemediationActionRepository {
  private final JdbcTemplate jdbc; private final EntityManager em;
  public FindingRemediationActionRepository(JdbcTemplate jdbc,EntityManager em){this.jdbc=jdbc;this.em=em;}
  public FindingRemediationAction save(FindingRemediationAction a){ReportType t=type(a);String table=table(t);int n=jdbc.update("update "+table+" set action_type=?,selected_date=?,remediation_owner=?,actor_user_id=?,created_at=? where id=?",a.getActionType(),a.getSelectedDate()==null?null:Date.valueOf(a.getSelectedDate()),a.getRemediationOwner(),a.getActorUserId(),Timestamp.from(a.getCreatedAt()),a.getId());if(n==0)jdbc.update("insert into "+table+" (id,finding_id,action_type,selected_date,remediation_owner,actor_user_id,created_at) values (?,?,?,?,?,?,?)",a.getId(),a.getFinding().getId(),a.getActionType(),a.getSelectedDate()==null?null:Date.valueOf(a.getSelectedDate()),a.getRemediationOwner(),a.getActorUserId(),Timestamp.from(a.getCreatedAt()));return a;}
  public void saveAll(ReportType type,Collection<FindingRemediationAction> actions){if(actions.isEmpty())return;String sql="insert into "+table(type)+" (id,finding_id,action_type,selected_date,remediation_owner,actor_user_id,created_at) values (?,?,?,?,?,?,?)";List<Object[]> values=actions.stream().map(a->new Object[]{a.getId(),a.getFinding().getId(),a.getActionType(),a.getSelectedDate()==null?null:Date.valueOf(a.getSelectedDate()),a.getRemediationOwner(),a.getActorUserId(),Timestamp.from(a.getCreatedAt())}).toList();jdbc.batchUpdate(sql,values);}
  public List<FindingRemediationAction> findByFindingIdOrderByCreatedAtDesc(UUID id){return byFinding(id,true);}
  public List<FindingRemediationAction> findByFindingIdIn(Collection<UUID> ids){if(ids.isEmpty())return List.of();List<FindingRemediationAction> all=new ArrayList<>();for(ReportType t:ReportType.values()){String marks=String.join(",",Collections.nCopies(ids.size(),"?"));all.addAll(jdbc.query("select * from "+table(t)+" where finding_id in ("+marks+")",(rs,n)->map(rs),ids.toArray()));}return all;}
  public Set<UUID> findIdsWithExistingAction(ReportType type,Collection<UUID> ids){if(ids.isEmpty())return Set.of();String marks=String.join(",",Collections.nCopies(ids.size(),"?"));String sql="select distinct finding_id from "+table(type)+" where finding_id in ("+marks+") and action_type<>'REMEDIATION_DATE'";return new HashSet<>(jdbc.query(sql,(rs,n)->rs.getObject(1,UUID.class),ids.toArray()));}
  public Map<UUID,String> findCurrentStatusTypes(ReportType type,Collection<UUID> ids){if(ids.isEmpty())return Map.of();Map<UUID,String> result=new HashMap<>();List<UUID> values=new ArrayList<>(ids);for(int from=0;from<values.size();from+=10000){List<UUID> chunk=values.subList(from,Math.min(values.size(),from+10000));String marks=String.join(",",Collections.nCopies(chunk.size(),"?"));String sql="select a.finding_id,a.action_type from "+table(type)+" a where a.action_type<>'REMEDIATION_DATE' and a.finding_id in ("+marks+") and not exists(select 1 from "+table(type)+" n where n.finding_id=a.finding_id and n.action_type<>'REMEDIATION_DATE' and (n.created_at>a.created_at or (n.created_at=a.created_at and n.id>a.id)))";jdbc.query(sql,rs->{result.put(rs.getObject(1,UUID.class),rs.getString(2));},chunk.toArray());}return result;}
  public Map<String,Map<String,Boolean>> bulkAvailability(String section,boolean admin,Long userId,String ip,String application,Collection<String> appTags){if(appTags.isEmpty())return Map.of();ReportType type=ReportType.valueOf(section);String finding=type.name()+"_finding",actions=table(type);String marks=String.join(",",Collections.nCopies(appTags.size(),"?"));String sql="select f.app_tag,f.risk_rating,count(distinct f.id),count(distinct coalesce(a.action_type,'<EMPTY>')) from "+finding+" f left join "+actions+" a on a.finding_id=f.id and a.action_type<>'REMEDIATION_DATE' and not exists(select 1 from "+actions+" n where n.finding_id=a.finding_id and n.action_type<>'REMEDIATION_DATE' and (n.created_at>a.created_at or (n.created_at=a.created_at and n.id>a.id))) where f.lifecycle_state='OPEN' and f.app_tag in ("+marks+") and lower(f.ip_address)=lower(?) and lower(f.application_name)=lower(?) and (?=true or " + FindingScope.predicate("f","?","?") + ") group by f.app_tag,f.risk_rating";List<Object> params=new ArrayList<>(appTags);Collections.addAll(params,ip,application,admin,userId,userId);Map<String,Map<String,Boolean>> result=new HashMap<>();jdbc.query(sql,rs->{String tag=rs.getString(1),risk=rs.getString(2);boolean allowed=rs.getLong(3)>1&&rs.getLong(4)==1;result.computeIfAbsent(tag,k->new HashMap<>()).put(risk,allowed);},params.toArray());return result;}
  public boolean existsByFindingId(UUID id){for(ReportType t:ReportType.values())if(jdbc.queryForObject("select count(*) from "+table(t)+" where finding_id=?",Long.class,id)>0)return true;return false;}
  public List<Object[]> aggregateCurrentActions(String section,boolean admin,Long userId,String application,String appTag,String risk,String compliance,String environment){ReportType t=ReportType.valueOf(section);String sql="select a.action_type,count(*) from "+table(t)+" a join "+t.name()+"_finding f on f.id=a.finding_id where a.action_type<>'REMEDIATION_DATE' and not exists(select 1 from "+table(t)+" n where n.finding_id=a.finding_id and n.action_type<>'REMEDIATION_DATE' and (n.created_at>a.created_at or (n.created_at=a.created_at and n.id>a.id))) and (cast(? as varchar) is null or lower(f.application_name)=lower(?)) and (cast(? as varchar) is null or lower(f.app_tag)=lower(?)) and (cast(? as varchar) is null or lower(f.risk_rating)=lower(?)) and (cast(? as varchar) is null or lower(f.compliance_status)=lower(?)) and (cast(? as varchar) is null or lower(f.environment)=lower(?)) and (?=true or " + FindingScope.predicate("f","?","?") + ") group by a.action_type";return jdbc.query(sql,(rs,n)->new Object[]{rs.getString(1),rs.getLong(2)},application,application,appTag,appTag,risk,risk,compliance,compliance,environment,environment,admin,userId,userId);}
  public List<Object[]> summarizeCurrentByAppTags(String section,boolean admin,Long userId,Collection<String> appTags,
          String ip,String application,String appTag,String risk,String severity,String compliance,String environment,String query) {
      ReportType type=ReportType.valueOf(section);
      if(appTags.isEmpty()) return List.of();
      String marks=String.join(",",Collections.nCopies(appTags.size(),"?"));
      String sql="""
          select coalesce(f.ip_address,''),coalesce(f.application_name,''),coalesce(f.app_tag,''),
                 a.action_type,a.selected_date,count(*)
          from %1$s_finding f
          join lateral (
              select x.action_type,x.selected_date,x.created_at from %1$s_remediation_action x
              where x.finding_id=f.id
              order by x.created_at desc,x.id desc limit 1
          ) a on true
          where f.lifecycle_state='OPEN' and coalesce(f.app_tag,'') in (%2$s)
            and (cast(? as varchar) is null or lower(f.ip_address)=lower(?))
            and (cast(? as varchar) is null or lower(f.application_name)=lower(?))
            and (cast(? as varchar) is null or lower(f.app_tag)=lower(?))
            and (cast(? as varchar) is null or lower(f.risk_rating)=lower(?))
            and (cast(? as varchar) is null or lower(f.severity)=lower(?))
            and (cast(? as varchar) is null or lower(f.compliance_status)=lower(?))
            and (cast(? as varchar) is null or lower(f.environment)=lower(?))
            and (cast(? as varchar) is null or lower(coalesce(f.display_name,'')) like concat('%%',lower(?),'%%')
                 or lower(coalesce(f.uid,f.record_id,'')) like concat('%%',lower(?),'%%'))
            and (?=true or %3$s)
            and not exists (
                select 1 from %1$s_reconciliation_all e join import_%1$s_batch b on b.id=e.batch_id
                where e.finding_id=f.id and e.event_type='REOPENED' and b.status='COMMITTED'
                and e.occurred_at>a.created_at)
          group by 1,2,3,4,5 order by 1,2,3,4,5
          """.formatted(type.name(),marks,FindingScope.predicate("f","?","?"));
      List<Object> args=new ArrayList<>(appTags);
      Collections.addAll(args,ip,ip,application,application,appTag,appTag,risk,risk,severity,severity,
              compliance,compliance,environment,environment,query,query,query,admin,userId,userId);
      return jdbc.query(sql,(rs,n)->new Object[]{rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
              rs.getObject(5,java.time.LocalDate.class),rs.getLong(6)},args.toArray());
  }
  public long countCurrentWithoutRemediation(String section,boolean admin,Long userId,String application,String appTag,String risk,String compliance,String environment){ReportType t=ReportType.valueOf(section);String sql="select count(*) from "+t.name()+"_finding f where f.lifecycle_state='OPEN' and (cast(? as varchar) is null or lower(f.application_name)=lower(?)) and (cast(? as varchar) is null or lower(f.app_tag)=lower(?)) and (cast(? as varchar) is null or lower(f.risk_rating)=lower(?)) and (cast(? as varchar) is null or lower(f.compliance_status)=lower(?)) and (cast(? as varchar) is null or lower(f.environment)=lower(?)) and (?=true or " + FindingScope.predicate("f","?","?") + ") and not exists(select 1 from "+table(t)+" a where a.finding_id=f.id and a.action_type<>'REMEDIATION_DATE')";return jdbc.queryForObject(sql,Long.class,application,application,appTag,appTag,risk,risk,compliance,compliance,environment,environment,admin,userId,userId);}
  private List<FindingRemediationAction> byFinding(UUID id,boolean ordered){List<FindingRemediationAction> all=new ArrayList<>();for(ReportType t:ReportType.values())all.addAll(jdbc.query("select * from "+table(t)+" where finding_id=? "+(ordered?"order by created_at desc":""),(rs,n)->map(rs),id));all.sort(Comparator.comparing(FindingRemediationAction::getCreatedAt).reversed());return all;}
  private FindingRemediationAction map(java.sql.ResultSet rs)throws java.sql.SQLException{Finding f=em.find(Finding.class,rs.getObject("finding_id",UUID.class));FindingRemediationAction a=new FindingRemediationAction(rs.getObject("id",UUID.class),f,rs.getString("action_type"),rs.getDate("selected_date")==null?null:rs.getDate("selected_date").toLocalDate(),rs.getString("actor_user_id"),rs.getTimestamp("created_at").toInstant());a.setRemediationOwner(rs.getString("remediation_owner"));return a;}
  private ReportType type(FindingRemediationAction a){return ReportType.valueOf(a.getFinding().getReportSection().getId());}
  private String table(ReportType t){return t.name()+"_remediation_action";}
}
