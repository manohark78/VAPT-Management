package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingObservation;
import com.company.vapt.finding.entity.FindingRemediationAction;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.report.entity.ReportSection;
import com.company.vapt.user.domain.UserScope;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Collection;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.UUID;

public interface FindingRemediationActionRepository extends JpaRepository<FindingRemediationAction, UUID> {
  List<FindingRemediationAction> findByFindingIdOrderByCreatedAtDesc(UUID findingId);

  boolean existsByFindingId(UUID findingId);

  List<FindingRemediationAction> findByFindingIdIn(Collection<UUID> findingIds);

  @Query("select a.actionType, count(a) from FindingRemediationAction a where a.actionType<>'REMEDIATION_DATE' and a.finding.reportSection.id=:sectionId and not exists (select newer.id from FindingRemediationAction newer where newer.finding=a.finding and newer.createdAt>a.createdAt and newer.actionType<>'REMEDIATION_DATE') and exists (select o.id from FindingObservation o join o.importBatch b where o.finding=a.finding and b.active=true and (:application is null or lower(o.applicationName)=lower(:application)) and (:appTag is null or lower(o.appTag)=lower(:appTag)) and (:riskRating is null or lower(o.riskRating)=lower(:riskRating)) and (:compliance is null or lower(o.complianceStatus)=lower(:compliance)) and (:environment is null or lower(o.environment)=lower(:environment)) and (:admin=true or exists (select s.id from com.company.vapt.user.domain.UserScope s where s.user.id=:userId and ((s.ipAddress is not null and lower(s.ipAddress)=lower(o.ipAddress)) or (s.applicationName is not null and lower(s.applicationName)=lower(o.applicationName)))))) group by a.actionType")
  List<Object[]> aggregateCurrentActions(@Param("sectionId") String sectionId, @Param("admin") boolean admin,
      @Param("userId") Long userId, @Param("application") String application, @Param("appTag") String appTag,
      @Param("riskRating") String riskRating, @Param("compliance") String compliance,
      @Param("environment") String environment);

  @Query(value = """
      select coalesce(o.app_tag,''),a.action_type,a.selected_date,count(distinct f.id)
      from finding_remediation_action a
      join finding f on f.id=a.finding_id
      join finding_observation o on o.finding_id=f.id
      join import_batch b on b.id=o.import_batch_id and b.is_active=true
      where o.report_section_id=:sectionId and coalesce(o.app_tag,'') in (:appTags)
        and (:ip is null or lower(o.ip_address)=lower(cast(:ip as varchar)))
        and (:application is null or lower(o.application_name)=lower(cast(:application as varchar)))
        and (:appTag is null or lower(o.app_tag)=lower(cast(:appTag as varchar)))
        and (:riskRating is null or lower(o.risk_rating)=lower(cast(:riskRating as varchar)))
        and (:severity is null or lower(o.severity)=lower(cast(:severity as varchar)))
        and (:compliance is null or lower(o.compliance_status)=lower(cast(:compliance as varchar)))
        and (:environment is null or lower(o.environment)=lower(cast(:environment as varchar)))
        and (:query is null or lower(coalesce(o.display_name,'')) like concat('%',lower(cast(:query as varchar)),'%') or lower(f.source_uid) like concat('%',lower(cast(:query as varchar)),'%'))
        and (:admin=true or exists(
            select 1 from user_scope s where s.user_id=:userId
              and ((s.ip_address is not null and lower(s.ip_address)=lower(o.ip_address))
                or (s.application_name is not null and lower(s.application_name)=lower(o.application_name)))
        ))
        and not exists(select newer.id from finding_remediation_action newer
            where newer.finding_id=a.finding_id
              and ((a.action_type='REMEDIATION_DATE' and newer.action_type='REMEDIATION_DATE')
                or (a.action_type<>'REMEDIATION_DATE' and newer.action_type<>'REMEDIATION_DATE'))
              and (newer.created_at>a.created_at or (newer.created_at=a.created_at and newer.id>a.id)))
      group by coalesce(o.app_tag,''),a.action_type,a.selected_date
      order by coalesce(o.app_tag,''),a.action_type,a.selected_date
      """, nativeQuery = true)
  List<Object[]> summarizeCurrentByAppTags(@Param("sectionId") String sectionId, @Param("admin") boolean admin,
      @Param("userId") Long userId, @Param("appTags") Collection<String> appTags,
      @Param("ip") String ip, @Param("application") String application, @Param("appTag") String appTag,
      @Param("riskRating") String riskRating, @Param("severity") String severity,
      @Param("compliance") String compliance, @Param("environment") String environment, @Param("query") String query);

  @Query("select count(f) from Finding f where f.reportSection.id=:sectionId and f.lifecycleState='OPEN' and exists (select o.id from FindingObservation o join o.importBatch b where o.finding=f and b.active=true and (:application is null or lower(o.applicationName)=lower(:application)) and (:appTag is null or lower(o.appTag)=lower(:appTag)) and (:riskRating is null or lower(o.riskRating)=lower(:riskRating)) and (:compliance is null or lower(o.complianceStatus)=lower(:compliance)) and (:environment is null or lower(o.environment)=lower(:environment)) and (:admin=true or exists (select s.id from com.company.vapt.user.domain.UserScope s where s.user.id=:userId and ((s.ipAddress is not null and lower(s.ipAddress)=lower(o.ipAddress)) or (s.applicationName is not null and lower(s.applicationName)=lower(o.applicationName)))))) and not exists (select a.id from FindingRemediationAction a where a.finding=f and a.actionType<>'REMEDIATION_DATE')")
  long countCurrentWithoutRemediation(@Param("sectionId") String sectionId, @Param("admin") boolean admin,
      @Param("userId") Long userId, @Param("application") String application, @Param("appTag") String appTag,
      @Param("riskRating") String riskRating, @Param("compliance") String compliance,
      @Param("environment") String environment);
}
