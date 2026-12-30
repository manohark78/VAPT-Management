package com.company.vapt.cmdb.service;

import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.coordination.DatabaseAdvisoryLock;
import com.company.vapt.enrichment.service.CmdbVersionSnapshotService;
import com.company.vapt.finding.service.UniversalDashboardCache;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.repository.ReportSectionLockRepository;
import com.company.vapt.user.service.UserScopeService;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

@Service
public class CmdbRefreshWorker {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final DatabaseAdvisoryLock leases;
    private final ReportSectionLockRepository locks;
    private final CmdbRefreshQueue queue;
    private final MappingDeltaStore store;
    private final CmdbVersionSnapshotService versions;
    private final ImportBatchRepository batches;
    private final UniversalDashboardCache dashboards;
    private final UserScopeService users;
    private final AuditService audit;
    @Value("${vapt.cmdb.refresh-enabled:true}") private boolean enabled;
    public CmdbRefreshWorker(JdbcTemplate db,PlatformTransactionManager tm,DatabaseAdvisoryLock leases,
            ReportSectionLockRepository locks,CmdbRefreshQueue queue,MappingDeltaStore store,
            CmdbVersionSnapshotService versions,ImportBatchRepository batches,UniversalDashboardCache dashboards,
            UserScopeService users,AuditService audit) {
        this.db=db; this.tx=new TransactionTemplate(tm); this.leases=leases; this.locks=locks;
        this.queue=queue; this.store=store; this.versions=versions; this.batches=batches;
        this.dashboards=dashboards; this.users=users; this.audit=audit;
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    record Job(long id,int revision,boolean undo,String actor) {}
    private static final String ACTIVE="status in ('QUEUED','RUNNING','UNDO_QUEUED','UNDO_RUNNING')";
    @Scheduled(fixedDelayString="${vapt.cmdb.refresh-poll-ms:2000}")
    public void poll() { if(enabled) dispatchNext(); }

    public void dispatchNext() {
        if(!Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from cmdb_refresh where "+ACTIVE+")",Boolean.class))) return;
        // Import and refresh cannot publish over one another, even on separate JVMs.
        try(var lease=leases.tryAcquire("vapt:import-worker")) {
            if(lease==null)return;
            var jobs=db.query("select * from cmdb_refresh where "+ACTIVE+" order by id limit 1",(rs,i)->{
                boolean undo=rs.getString("status").startsWith("UNDO");
                return new Job(rs.getLong("id"),rs.getInt("revision"),undo,rs.getString(undo?"undo_actor":"actor"));
            });
            if(jobs.isEmpty())return;
            Job job=jobs.getFirst();
            try {
                if(job.undo) {
                    update(job,"status='UNDO_RUNNING',current_section='Restoring mappings'");
                } else prepare(job);
                tx.executeWithoutResult(s->publish(job));
                dashboards.invalidateAll();
            } catch(Superseded ignored) {
                // The new revision will start from the unchanged live mappings.
            } catch(Exception ex) {
                LoggerFactory.getLogger(getClass()).error("CMDB mapping refresh failed job={}",job.id,ex);
                db.update("update cmdb_refresh set status=?,message=? where id=? and revision=? and "+ACTIVE,
                        job.undo?"COMPLETED":"FAILED","No changes committed. Review the job log before retrying.",job.id,job.revision);
            }
        }
    }

    private static class Superseded extends RuntimeException {}
    private void update(Job job,String set,Object...args) {
        Object[] params=Arrays.copyOf(args,args.length+2);
        params[args.length]=job.id;params[args.length+1]=job.revision;
        if(db.update("update cmdb_refresh set "+set+" where id=? and revision=? and "+ACTIVE,params)!=1)
            throw new Superseded();
    }
    private boolean affected(ReportType type,Set<String> datasets) {
        if(datasets.contains("OWNER_EMAIL_MAPPING"))return true;
        if(type==ReportType.appsec_findings_pt)return false;
        if(datasets.contains("APPLICATION_INVENTORY") || type==ReportType.internal_va)return true;
        return datasets.contains(type==ReportType.verizon_network_pt?"NETWORK":"GCP");
    }
    private UUID active(String section) {
        return db.queryForObject("select (select id from import_"+section+"_batch where is_active)",UUID.class);
    }
    private void prepare(Job job) {
        update(job,"status='RUNNING',reports='{}',current_section='Checking CMDB versions',processed=0,total=0");
        db.update("delete from cmdb_mapping_delta where job_id=?",job.id);
        var snapshot=versions.capture();
        var datasets=new HashSet<>(db.queryForList("select jsonb_object_keys(target_versions) from cmdb_refresh where id=?",String.class,job.id));
        update(job,"pinned_versions=(select jsonb_object_agg(dataset_key,id) from cmdb_import_batch where stage='ACTIVE')");
        for(ReportType type:ReportType.values()) {
            String section=type.name();
            UUID batch=active(section);
            boolean apply=affected(type,datasets);
            String state=!apply?"Unaffected":batch==null?"No published report":"Checked";
            if(apply && batch!=null) {
                if(!snapshot.completeFor(section)) throw new IllegalStateException("Missing active inventory for "+section);
                update(job,"current_section=?,processed=0,total=0",section);
                store.prepare(job.id,type,batches.findById(batch).orElseThrow(),snapshot,(done,total)->
                        tx.executeWithoutResult(s->update(job,"processed=?,total=?",done,total)));
            }
            update(job,"""
                reports=reports||jsonb_build_object(?::text,(select jsonb_build_object(
                'batch',?::uuid,'state',?::text,'changed',count(*),
                'owners',count(*) filter(where before_values->>'owner_email' is distinct from after_values->>'owner_email'),
                'identified',count(*) filter(where (coalesce(before_values->>'owner_email','') not like '%@%' and after_values->>'owner_email' like '%@%')
                    or (coalesce(before_values->>'asset','Unidentified')='Unidentified' and after_values->>'asset'<>'Unidentified')
                    or (coalesce(before_values->>'application_name','Unidentified')='Unidentified' and after_values->>'application_name'<>'Unidentified')))
                from cmdb_mapping_delta where job_id=? and section=?))
                """,section,batch,state,job.id,section);
        }
        update(job,"current_section='Publishing mappings',processed=0,total=0");
    }

    private void publish(Job job) {
        queue.lock();
        update(job,"message=null");
        var sections=db.queryForList("select key from cmdb_refresh,lateral jsonb_each(reports) where id=? and value->>'state'<>'Unaffected' order by key",
                String.class,job.id);
        for(String section:sections) locks.lock(section);
        queue.verifyReports(job.id);
        if(job.undo) {
            int deactivated=db.update("""
                update cmdb_import_batch v set stage='READY' from cmdb_refresh j
                where j.id=? and v.id=(j.target_versions->>v.dataset_key)::uuid and v.stage='ACTIVE'
                """,job.id);
            int restored=db.update("""
                update cmdb_import_batch v set stage='ACTIVE' from cmdb_refresh j
                where j.id=? and v.id=(j.previous_versions->>v.dataset_key)::uuid and v.status='READY'
                """,job.id);
            if(restored!=deactivated || restored!=db.queryForObject("select count(*) from cmdb_refresh,lateral jsonb_each(previous_versions) where id=?",Integer.class,job.id))
                throw new IllegalStateException("Cannot restore previous CMDB versions");
        }
        int total=0;
        for(String section:sections) {
            int expected=db.queryForObject("select count(*) from cmdb_mapping_delta where job_id=? and section=?",Integer.class,job.id,section);
            if(expected==0)continue;
            int changed=store.publish(job.id,ReportType.valueOf(section),job.undo);
            if(changed!=expected)throw new IllegalStateException("Mapping changed during publication");
            total+=changed;
            users.provisionMappedOwnerUsers(db.queryForList("select distinct email from "+section+"_finding f "+
                    "join cmdb_mapping_delta d on d.finding_id=f.id cross join lateral (values(f.owner_email),(f.cm5),(f.cm6)) m(email) "+
                    "where d.job_id=? and d.section=? and email like '%@%'",String.class,job.id,section));
            db.update("insert into "+section+"_finding_totals select * from "+section+"_grouped");
            db.queryForList("select refresh_dashboard_models(?)",section);
            // Previously generated workbooks may include IPs no longer assigned to the requester.
            db.update("""
                update report_export_job set status=case when status='COMPLETED' then status else 'CANCELLED' end,
                  expires_at=now(),completed_at=coalesce(completed_at,now()),error_message='Mappings changed. Export again.'
                where report_type=? and actor_role='USER' and status in ('RUNNING','QUEUED','COMPLETED')
                """,section);
        }
        audit.recordInWorkflowTransaction(job.actor,"ADMIN",job.undo?"CMDB_REFRESH_ROLLED_BACK":"CMDB_REFRESH_PUBLISHED",
                "CMDB_REFRESH",Long.toString(job.id),"changed="+total);
        update(job,job.undo?"status='ROLLED_BACK',reversed_at=clock_timestamp(),current_section=null":
                "status='COMPLETED',finished_at=clock_timestamp(),current_section=null");
    }
}
