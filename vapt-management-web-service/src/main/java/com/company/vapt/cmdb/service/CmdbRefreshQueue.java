package com.company.vapt.cmdb.service;

import com.company.vapt.common.exception.ConflictException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class CmdbRefreshQueue {
    private final JdbcTemplate db;
    public CmdbRefreshQueue(JdbcTemplate db) { this.db=db; }

    // Held only while changing the queue or publishing. Never while resolving targets.
    void lock() {
        db.query("select pg_advisory_xact_lock(hashtextextended('cmdb:refresh',0))", rs -> {});
    }

    void enqueue(String dataset,UUID oldId,UUID newId,String actor) {
        if (Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from cmdb_refresh where status in ('UNDO_QUEUED','UNDO_RUNNING'))",Boolean.class)))
            throw new ConflictException("REFRESH_BUSY","Finish the CMDB rollback before activating another version.");
        // A second activation during preparation supersedes the plan. Retain the first baseline for undo.
        int merged=db.update("""
            update cmdb_refresh set revision=revision+1,status='QUEUED',actor=?,message=null,
                previous_versions=jsonb_build_object(?::text,?::uuid)||previous_versions,
                target_versions=target_versions||jsonb_build_object(?::text,?::uuid),
                reports='{}',processed=0,total=0,current_section=null
            where status in ('RUNNING','QUEUED','FAILED')
            """,actor,dataset,oldId,dataset,newId);
        if(merged==0) db.update("""
            insert into cmdb_refresh(status,actor,previous_versions,target_versions)
            values('QUEUED',?,jsonb_build_object(?::text,?::uuid),jsonb_build_object(?::text,?::uuid))
            """,actor,dataset,oldId,dataset,newId);
    }

    public Map<String,Object> latest() {
        var jobs=db.queryForList("""
            select id,status,revision,current_section,processed,total,message,
                   reports::text as sections,target_versions::text as datasets,created_at,finished_at,reversed_at
            from cmdb_refresh order by id desc limit 1
            """);
        return jobs.isEmpty()?Map.of():jobs.getFirst();
    }

    @Transactional
    public void request(long id,String actor,boolean undo) {
        lock();
        String state=undo?"COMPLETED":"FAILED";
        if(undo) verifyReports(id);
        int changes=db.update("""
            update cmdb_refresh set status=case when status='FAILED' then 'QUEUED' else 'UNDO_QUEUED' end,
                undo_actor=case when status='FAILED' then null else ? end,message=null,current_section=null,
                processed=0,total=0
            where id=? and id=(select max(id) from cmdb_refresh) and status=?
            """,actor,id,state);
        if(changes!=1) throw new ConflictException("REFRESH_CHANGED","Refresh status changed. Reload and try again.");
    }

    void verifyReports(long id) {
        for(var entry:db.queryForList("select key,value->>'batch' batch from cmdb_refresh, lateral jsonb_each(reports) where id=? and value->>'state'<>'Unaffected'",id)) {
            String section=com.company.vapt.report.domain.ReportType.valueOf(entry.get("key").toString()).name();
            String batch=db.queryForObject("select (select id::text from import_"+section+"_batch where is_active)",String.class);
            if(!Objects.equals(batch,entry.get("batch")))
                throw new ConflictException("REPORT_CHANGED","A report has changed. Reactivate the prior CMDB version to refresh the new reports.");
        }
    }
}
