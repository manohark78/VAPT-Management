package com.company.vapt.user.service;

import com.company.vapt.report.domain.ReportType;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Reserve work with short leases. Do not hold a DB connection while contacting Outlook. */
@Service
@ConditionalOnProperty(name="vapt.mail.enabled",havingValue="true")
public class ReportNoticeWorker {
    private final JdbcTemplate jdbc;
    private final OutlookDelivery delivery;
    private final String base;
    public ReportNoticeWorker(JdbcTemplate jdbc,OutlookDelivery delivery,@Value("${vapt.mail.base-url}") String base) {
        this.jdbc=jdbc; this.delivery=delivery;
        if(!base.matches("https://[a-zA-Z0-9.-]+(:[0-9]+)?/?")) throw new IllegalArgumentException("Use the HTTPS application origin");
        this.base=base.replaceFirst("/$","");
    }
    record Work(UUID id,ReportType section,long user,String kind,int attempts) {}

    @Scheduled(fixedDelayString="${vapt.mail.poll-ms:30000}",scheduler="noticeScheduler")
    public void drain() {
        for(int i=0;i<30;i++){
            var jobs=jdbc.query("""
                with candidate as (select batch_id,kind,recipient_id from report_notice
                where status in ('PENDING','SENDING') and due_at<=now() order by due_at
                limit 1 for update skip locked)
                update report_notice n set attempts=attempts+1,status='SENDING',due_at=now()+interval '10 minutes'
                from candidate c where n.batch_id=c.batch_id and n.kind=c.kind and n.recipient_id=c.recipient_id
                returning n.*
                """,(r,n)->new Work(r.getObject("batch_id",UUID.class),ReportType.valueOf(r.getString("section_id")),
                    r.getLong("recipient_id"),r.getString("kind"),r.getInt("attempts")));
            if(jobs.isEmpty()) return;
            var task=jobs.getFirst();
            try {finish(task,process(task));}
            catch(Exception ex){
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Delivery deferred for {} {} attempt {} ({})",
                        task.section,task.id,task.attempts,ex.getClass().getSimpleName());
                finish(task,task.attempts>=5?"FAILED":"PENDING");
                if(ex instanceof InterruptedException){Thread.currentThread().interrupt();return;}
            }
        }
    }

    private void finish(Work t,String status) {
        jdbc.update("update report_notice set status=?,completed_at=case when ?='PENDING' then null else now() end,"
                +"due_at=now()+interval '1 minute' * power(2,attempts) where batch_id=? and kind=? and recipient_id=? and attempts=?",
                status,status,t.id,t.kind,t.user,t.attempts);
    }

    String process(Work t) throws Exception {
        String s=t.section.name();
        boolean rca=t.kind.equals("RCA"), correction=t.kind.equals("CORRECTION");
        String recipient=" from app_user recipient where recipient.status='ACTIVE' and recipient.role='USER' ";
        if(rca){
            recipient+="and exists(select 1 from "+s+"_rca r join "+s+"_finding f on f.id=r.finding_id "
                    +"join "+s+"_reconciliation e on e.id=r.reopen_event_id join import_"+s+"_batch b on b.id=e.batch_id "
                    +"where r.id=? and r.status='PENDING' and f.lifecycle_state<>'WITHDRAWN' and b.status='COMMITTED' "
                    +"and r.submitted_by_user_id<>cast(recipient.id as text) and "+FindingScope.identity("f.cm5","recipient.id")+")";
        } else if(correction) {
            recipient+="and exists(select 1 from import_"+s+"_batch where id=? and status='ROLLED_BACK')";
        } else {
            recipient+="and exists(select 1 from import_"+s+"_batch where id=? and status='COMMITTED' and is_active) "
                    +"and exists(select 1 from "+s+"_counts f where f.lifecycle_state='OPEN' and "
                    +FindingScope.predicate("f","recipient.id","recipient.id")+")";
        }
        if(t.user==0) {
            int queued=jdbc.update("insert into report_notice(batch_id,section_id,kind,recipient_id,due_at) "
                    +"select ?,?,?,recipient.id,now()"+recipient+" on conflict do nothing",t.id,s,t.kind,t.id);
            return queued>0?"EXPANDED":"UNMAPPED";
        }
        var address=jdbc.queryForList("select recipient.email"+recipient+" and recipient.id=?",String.class,t.id,t.user);
        if(address.isEmpty()) return "SUPPRESSED";
        String subject=rca?"CM5 review requested":correction?"Publication withdrawn":"Report updated";
        String body=rca?"Please review the pending root cause analysis in your CM5 queue."
                :correction?"The earlier report was withdrawn. Check the latest published status before acting."
                :"Please review your assigned findings, update remediation dates and respond to outstanding items.";
        delivery.send(address.getFirst(),subject+" | "+t.section.getDisplayName(),
                body+"\n\n"+base+"/?section="+s.replace('_','-')+"\n\nInformation Security");
        return "SENT";
    }
}
