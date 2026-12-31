package com.company.vapt.finding;

import com.company.vapt.finding.service.PowerPointExportService;
import com.company.vapt.finding.service.ExecutiveSnapshotService.Section;
import com.company.vapt.common.exception.ValidationException;
import org.apache.poi.xslf.usermodel.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import java.io.*;
import java.time.LocalDate;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ExecutiveSnapshotIntegrationTest {
    @Autowired PowerPointExportService ppt;
    @Autowired com.company.vapt.finding.service.ExecutiveSnapshotService snapshots;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.company.vapt.finding.service.FindingWorkspaceService workspace;
    @Autowired com.company.vapt.finding.repository.FindingReadRepository reads;

    @Test @WithMockUser(username="manohar.kaloni@transunion.com",roles="ADMIN")
    void groupedReadsPreserveWeightsAndScope() {
        int rows=Integer.getInteger("vapt.read.rows",1200);
        UUID batch=publish("internal_va",first);
        jdbc.update("""
            insert into internal_va_finding(id,uid,first_seen_batch_id,last_seen_batch_id,lifecycle_state,
                    created_at,updated_at,ip_address,application_name,owner_email,cm5,cm6,app_tag,risk_rating,severity)
            select gen_random_uuid(),'test-'||i,?,?,'OPEN',now(),now(),'10.0.0.'||(i%200),'Portal',
                    'user'||(i%20)||'@test.invalid','Team','Team6','tag '||(i%5000),'High','High'
            from generate_series(1,?) i
            """,batch,batch,rows);
        jdbc.update("insert into internal_va_finding_totals select * from internal_va_grouped");
        jdbc.queryForList("select refresh_dashboard_models('internal_va')");
        var auth=SecurityContextHolder.getContext().getAuthentication();
        long t=System.nanoTime();
        var summary=ppt.overview(null,null).sections().stream().filter(s->s.id().equals("internal-va")).findFirst().orElseThrow();
        assertEquals((long)rows,summary.open());
        assertEquals((long)rows,summary.severity().get("High"));
        long snapshot=System.nanoTime();
        assertEquals(rows, workspace.dashboard("internal-va",auth,null,null,null,null,null,null,null).openFindings());
        long dashboard=System.nanoTime();
        assertEquals(rows,workspace.commentIpSummary("internal-va",auth).totalRecords());
        workspace.commentIps("internal-va",auth,0,50);
        workspace.commentApplications("internal-va","10.0.0.0",auth,0,50);
        assertEquals(0,reads.commentIpSummary("internal_va",false,-1L)[1]);
        long comments=System.nanoTime();
        workspace.data("internal-va",auth,0,25,"observedAt","desc",null,null,null,null,null,null,null,null);
        long page=System.nanoTime();
        var options=workspace.filterOptions("internal-va",auth);
        assertEquals(Math.min(rows,5000),options.get("appTags").size());
        assertTrue(options.get("applications").contains("Portal"));
        long filters=System.nanoTime();
        var coverage=reads.coverage("internal_va",true,null,null,null,null,null,null,null,null);
        assertEquals(rows,coverage.stream().mapToLong(r->r.pending()).sum());
        assertEquals(rows,coverage.stream().mapToLong(r->r.high()).sum());
        assertTrue(reads.coverage("internal_va",false,-1L,null,null,null,null,null,null,null).isEmpty());
        System.out.printf("READ_MS rows=%d overview=%d dashboard=%d comments=%d data=%d filters=%d coverage=%d%n",
                rows,(snapshot-t)/1000000,(dashboard-snapshot)/1000000,(comments-dashboard)/1000000,
                (page-comments)/1000000,(filters-page)/1000000,(System.nanoTime()-filters)/1000000);
    }
    @Test
    void scopedCoverageMatchesLiveRowsAcrossFiltersAndInvalidation() {
        Long viewer=jdbc.queryForObject("""
                insert into app_user(email,password_hash,full_name,role,created_at,updated_at)
                values ('scoped@test.invalid','unused','Scoped Reviewer','USER',now(),now()) returning id
                """,Long.class);
        jdbc.update("""
                insert into internal_va_finding(id,uid,lifecycle_state,created_at,updated_at,owner_email,cm5,
                    application_name,ip_address,risk_rating,app_tag)
                select gen_random_uuid(),'scope-'||i,'OPEN',now(),now(),
                    case when i<=2 then 'scoped@test.invalid' end,
                    case when i>=2 and i<=3 then 'Scoped Reviewer' end,
                    'Portal','10.1.1.1',case when i=1 then 'Low' else 'High' end,'tag-'||i
                from generate_series(1,4) i
                """);
        var live=reads.coverage("internal_va",false,viewer,null,null,null,null,null,null,null);
        jdbc.queryForList("select refresh_dashboard_models('internal_va')");
        assertEquals(3,live.stream().mapToLong(r->r.open()).sum());
        assertEquals(live,reads.coverage("internal_va",false,viewer,null,null,null,null,null,null,null));
        assertEquals(2,reads.coverage("internal_va",false,viewer,"portal",null,"high",null,null,null,null)
                .stream().mapToLong(r->r.open()).sum());
        assertTrue(reads.coverage("internal_va",false,viewer,null,"tag-4",null,null,null,null,null).isEmpty());
        assertEquals(3,((Number)reads.aggregateLifecycle("internal_va",false,viewer,null,null,null,null,null,null,null)
                .getFirst()[1]).longValue());
        jdbc.update("update internal_va_finding set cm5=null where uid='scope-3'");
        assertEquals(2,reads.coverage("internal_va",false,viewer,null,null,null,null,null,null,null)
                .stream().mapToLong(r->r.open()).sum());
    }

    @Test @WithMockUser(username="manohar.kaloni@transunion.com",roles="ADMIN")
    void remediationPivotCountsOnlyLatestActionPerOpenFindingInGroup() {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        jdbc.update("""
            insert into internal_va_finding(id,uid,lifecycle_state,created_at,updated_at,ip_address,application_name,app_tag,risk_rating)
            select gen_random_uuid(),'pivot-'||i,case when i<=6 or i=12 then 'OPEN' else 'CLOSED' end,now(),now(),
                '10.20.0.1',case when i=12 then 'Other' else 'Fraud' end,'FTP','High'
            from generate_series(1,12) i
            """);
        jdbc.update("""
            insert into internal_va_remediation_action(id,finding_id,action_type,actor_user_id,created_at)
            select gen_random_uuid(),id,'ALREADY_REMEDIATED','1',now() from internal_va_finding where uid like 'pivot-%'
            """);
        jdbc.update("""
            insert into internal_va_remediation_action(id,finding_id,action_type,actor_user_id,created_at)
            select gen_random_uuid(),id,'FALSE_POSITIVE_RAISED','1',now()-interval '1 day' from internal_va_finding where uid='pivot-1'
            """);
        var groups=workspace.commentGroups("internal-va",auth,0,50,"10.20.0.1",null,null,null,null,null,null,null).content();
        assertEquals(2,groups.size());
        assertEquals("REMEDIATED (6)",groups.getFirst().remediationSummary());
        assertEquals("REMEDIATED (1)",groups.getLast().remediationSummary());
        jdbc.update("""
            insert into internal_va_remediation_action(id,finding_id,action_type,selected_date,actor_user_id,created_at)
            select gen_random_uuid(),id,'REMEDIATION_DATE',current_date+5,'1',now()+interval '1 second' from internal_va_finding where uid='pivot-1'
            """);
        var summary=workspace.dashboard("internal-va",auth,null,null,null,null,null,null,null);
        assertEquals(1L,summary.remediation().get("REMEDIATION_DATE"));
        assertEquals(6L,summary.remediation().get("REMEDIATED"));
        assertEquals(7,workspace.data("internal-va",auth,0,25,"observedAt","desc",null,null,null,null,null,null,null,"10.20.0.1").totalElements());
    }

    @Autowired com.company.vapt.finding.repository.ReconciliationTrendRepository trends;
    @Autowired com.company.vapt.finding.service.FindingArchivalService archival;

    @Test
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    void browseModelsFollowScopeChangesAndFallBackAfterInvalidation() {
        Long viewer=jdbc.queryForObject("""
                insert into app_user(email,password_hash,full_name,role,created_at,updated_at)
                values ('viewer@test.invalid','unused','Viewer','USER',now(),now()) returning id
                """,Long.class);
        UUID batch=publish("internal_va",first);
        for(int i=1;i<=3;i++) {
            UUID id=finding("internal_va",batch,"OPEN",null);
            jdbc.update("update internal_va_finding set ip_address=?,app_tag=?,owner_email=?,cm5=? where id=?",
                    "10.0.0."+i,"tag"+i,i<3?"viewer@test.invalid":null,i==1?"Viewer":null,id);
            jdbc.update("insert into internal_va_batch_presence(finding_id,batch_id,classification) values(?,?,'NEW')",id,batch);
        }
        var type=com.company.vapt.report.domain.ReportType.internal_va;
        var ids=java.util.List.of(batch);
        var live=trends.findByBatches(type,ids,false,viewer);
        assertEquals(2,live.get(batch).openFindings());
        jdbc.queryForList("select refresh_dashboard_models('internal_va')");
        assertEquals(3,jdbc.queryForObject("select sum(n) from internal_va_trend_buckets",Integer.class));
        assertEquals(live,trends.findByBatches(type,ids,false,viewer));
        archival.archiveOldSnapshots();
        archival.archiveOldSnapshots();
        assertEquals(3,jdbc.queryForObject("select count(*) from internal_va_batch_presence_archive",Integer.class));
        assertEquals(3,jdbc.queryForObject("select sum(n) from internal_va_trend_buckets",Integer.class));
        assertEquals(live,trends.findByBatches(type,ids,false,viewer));
        assertEquals(3,trends.findByBatches(type,ids,true,viewer).get(batch).newFindings());
        assertEquals(java.util.List.of("tag1","tag2"),reads.filterOptions("internal_va",false,viewer).get("appTags"));
        jdbc.update("insert into user_scope(user_id,application_name,created_at) values(?,'Portal',now())",viewer);
        assertEquals(3,trends.findByBatches(type,ids,false,viewer).get(batch).openFindings());
        assertEquals(3,reads.filterOptions("internal_va",false,viewer).get("appTags").size());
        jdbc.update("delete from user_scope where user_id=?",viewer);
        jdbc.update("update internal_va_finding set owner_email=null,cm5=null");
        assertTrue(trends.findByBatches(type,ids,false,viewer).isEmpty());
        assertTrue(reads.filterOptions("internal_va",false,viewer).get("appTags").isEmpty());
    }

    private final LocalDate first=LocalDate.of(2022,2,1);
    private UUID publish(String section,LocalDate day) {
        UUID id=UUID.randomUUID();
        jdbc.update("insert into import_"+section+"_batch(id,file_name,stored_path,file_hash,file_size,status,complete_snapshot,uploaded_by,created_at,completed_at,report_date)"+
                " values(?, 'scan.csv','test',?,123,'COMMITTED',true,'1',?::date + interval '9 hours',?::date + interval '10 hours',?)",
                id,id.toString(),day,day,day);
        return id;
    }
    private UUID finding(String section,UUID batch,String state,String exposed) {
        UUID id=UUID.randomUUID();
        String identity=section.startsWith("appsec")?"record_id":"uid";
        jdbc.update("insert into "+section+"_finding(id,"+identity+",first_seen_batch_id,last_seen_batch_id,lifecycle_state,created_at,updated_at,"+
                "asset,owner_email,cm5,cm6,application_name,public_facing_application,severity,compliance_status) values(?,?,?,?,?,now(),now(),'Server','a@company.test','B','C','Portal',?,'High','Within SLA')",
                id,id.toString(),batch,batch,state,exposed);
        return id;
    }
    @Test @WithMockUser(username="manohar.kaloni@transunion.com",roles="ADMIN")
    void dataPageReturnsLatestActiveWorkflowWithoutExpandingHistory() {
        UUID id=finding("internal_va",publish("internal_va",first),"OPEN",null);
        jdbc.update("""
            insert into internal_va_remediation_action(id,finding_id,action_type,selected_date,actor_user_id,created_at)
            values(gen_random_uuid(),?,'FALSE_POSITIVE_RAISED',null,'1',now()-interval '2 days'),
                  (gen_random_uuid(),?,'ALREADY_REMEDIATED',null,'1',now()-interval '1 day'),
                  (gen_random_uuid(),?,'REMEDIATION_DATE',?,'1',now())
            """,id,id,id,first.plusDays(10));
        jdbc.update("""
            insert into internal_va_comment(id,finding_id,ip_address,application_name,app_tag,comment_text,
                    actor_user_id,created_at,updated_at,deleted,version)
            select gen_random_uuid(),?,'10.0.0.1','Portal','tag','comment '||i,'1',
                   now()+i*interval '1 second',now(),i=3,0 from generate_series(1,3) i
            """,id);
        var auth=SecurityContextHolder.getContext().getAuthentication();
        var rows=workspace.data("internal-va",auth,0,25,"observedAt","desc",null,null,null,null,null,null,null,null).content();
        assertEquals(1,rows.size());
        var row=rows.getFirst();
        assertEquals("REMEDIATED",row.remediationAction());
        assertEquals(first.plusDays(10),row.remediationDate());
        assertEquals("comment 2",row.latestCommentText());
        assertNotNull(row.latestCommentCreatedAt());
    }

    @Test @WithMockUser(roles="USER")
    void deniesAggregateAccess() {
        assertThrows(AccessDeniedException.class,()->ppt.overview(null,null));
    }
    @Test @WithMockUser(username="manohar.kaloni@transunion.com",roles="ADMIN")
    void comparesCohortsAndGeneratesAllSlides() throws Exception {
        LocalDate second=first.plusWeeks(1);
        UUID b1=publish("internal_va",first), b2=publish("internal_va",second);
        UUID carried=finding("internal_va",b1,"OPEN",null);
        UUID closed=finding("internal_va",b1,"CLOSED",null);
        UUID fresh=finding("internal_va",b2,"OPEN",null);
        jdbc.update("update internal_va_finding set cm5=null,owner_email=null where id=?",fresh);
        jdbc.update("insert into internal_va_reconciliation(id,finding_id,batch_id,event_type,occurred_at) values(?,?,?,'CLOSED',?::date)",UUID.randomUUID(),closed,b2,second);
        jdbc.update("insert into internal_va_finding_change(id,finding_id,batch_id,field_name,old_value,new_value) values(?,?,?,'severity','Medium','High')",UUID.randomUUID(),carried,b2);
        jdbc.update("insert into internal_va_remediation_action(id,finding_id,action_type,selected_date,actor_user_id,created_at) values(?,?,'REMEDIATION_DATE',?,'1',?::date)",UUID.randomUUID(),carried,first.plusDays(2),first.plusDays(1));
        UUID app=publish("appsec_findings_pt",second);
        finding("appsec_findings_pt",app,"OPEN","Yes");
        finding("appsec_findings_pt",app,"OPEN","No");
        finding("appsec_findings_pt",app,"OPEN","No");
        finding("appsec_findings_pt",app,"OPEN",null);
        Section before=ppt.overview(null,first).sections().stream().filter(s->s.id().equals("internal-va")).findFirst().orElseThrow();
        assertEquals(2L,before.open());
        assertEquals(1L,before.severity().get("Medium"));
        assertEquals(2L,before.unanswered());
        var live=ppt.overview(null,null);
        var coverage=reads.coverage("internal_va",true,null,null,null,null,null,null,null,null);
        jdbc.queryForList("select refresh_dashboard_models('internal_va')");
        var cached=ppt.overview(null,null);
        assertEquals(live.sections(),cached.sections());
        assertEquals(live.owners(),cached.owners());
        assertEquals(coverage,reads.coverage("internal_va",true,null,null,null,null,null,null,null,null));
        var summary=ppt.overview(first,second);
        assertEquals(snapshots.read(first,second,null,null,null).overview(),summary);
        Section now=summary.sections().stream().filter(s->s.id().equals("internal-va")).findFirst().orElseThrow();
        assertEquals(b2,now.batch().id());
        assertEquals(2L,now.baselineOpen());
        assertEquals(1L,now.remaining());
        assertEquals(2L,now.open());
        assertEquals(1L,now.unanswered());
        assertEquals(1L,now.missed());
        assertEquals(1L,now.unidentified());
        assertNull(summary.sections().stream().filter(s->s.id().equals("wiz-va")).findFirst().orElseThrow().open());
        assertThrows(ValidationException.class,()->ppt.overview(second,first));
        assertThrows(ValidationException.class,()->ppt.overview(null,LocalDate.now().plusDays(2)));
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        ppt.writeExecutiveDeck(SecurityContextHolder.getContext().getAuthentication(),first,second,bytes);
        try(XMLSlideShow deck=new XMLSlideShow(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertTrue(deck.getSlides().size()>=15);
            int cells=0;
            for(var slide:deck.getSlides()) {
                for(var shape:slide.getShapes()) if(shape instanceof org.apache.poi.xslf.usermodel.XSLFTable table) {
                    for(var row:table.getRows()) for(var cell:row.getCells()) {
                        var xml=(org.openxmlformats.schemas.drawingml.x2006.main.CTTableCell)cell.getXmlObject();
                        assertNotNull(xml.getTxBody().getBodyPr(),"Table cells need a:bodyPr");
                        assertTrue(xml.getTxBody().validate(),"Invalid table cell text body");
                        cells++;
                    }
                }
            }
            assertTrue(cells>0);
            var slides=java.util.stream.IntStream.range(0,deck.getSlides().size()).mapToObj(i->text(deck,i)).toList();
            assertEquals(1,slides.stream().filter(x->x.contains("AppSec PT ·") || x.contains("AppSec Findings PT ·")).count());
            assertTrue(slides.stream().anyMatch(x->x.contains("AppSec PT · Remediation") && x.contains("4 open at cutoff")));
            assertTrue(slides.stream().anyMatch(x->x.contains("Findings by owner")));
            assertTrue(slides.stream().anyMatch(x->x.contains("Open by response") && x.contains("No response")));
            assertTrue(slides.getLast().contains("Unidentified mappings"));
            assertTrue(text(deck,0).contains("INCOMPLETE"));
        }
    }
    @Test @WithMockUser(username="manohar.kaloni@transunion.com",roles="ADMIN")
    void deckMapsNamesAndGapsToTheirOwnColumnsAtTheSelectedCutoff() throws Exception {
        UUID batch=publish("internal_va",first);
        for(int i=0;i<10;i++) {
            UUID id=finding("internal_va",batch,"OPEN",null);
            jdbc.update("update internal_va_finding set owned_by='Alice Owner',application_name=?,cm5='Maya Lead',cm6=null where id=?",
                    "Application "+i,id);
        }
        UUID app=finding("appsec_findings_pt",publish("appsec_findings_pt",first),"OPEN",null);
        jdbc.update("update appsec_findings_pt_finding set owner_email='b@company.test',primary_owner='Bob Primary',"
                +"owned_by='Wrong Owner',cm5='98765',cm6='Chris Head',application_name='Payment API' where id=?",app);
        var bytes=new ByteArrayOutputStream();
        ppt.writeExecutiveDeck(SecurityContextHolder.getContext().getAuthentication(),null,first,bytes);
        try(var deck=new XMLSlideShow(new ByteArrayInputStream(bytes.toByteArray()))) {
            int gapRows=0,owners=0;
            for(var slide:deck.getSlides()) for(var shape:slide.getShapes()) if(shape instanceof XSLFTable table) {
                var header=table.getRows().getFirst().getCells().stream().map(XSLFTextShape::getText).toList();
                for(var line:table.getRows().subList(1,table.getRows().size())) {
                    var cells=line.getCells().stream().map(XSLFTextShape::getText).toList();
                    assertFalse(cells.stream().anyMatch(x->x.contains("@")||x.contains("Wrong Owner")),cells.toString());
                    if(header.getFirst().equals("Owner") && cells.getFirst().equals("Alice Owner")) owners++;
                    if(!header.contains("CM5")) continue;
                    assertEquals(java.util.List.of("Report","Application","Owner","CM5","CM6","Open findings"),header);
                    if(cells.get(1).equals("Payment API"))
                        assertEquals(java.util.List.of("Bob Primary","Unidentified","Chris Head","1"),cells.subList(2,6));
                    else assertEquals(java.util.List.of("Alice Owner","Maya Lead","Unidentified","1"),cells.subList(2,6));
                    gapRows++;
                }
            }
            assertTrue(owners>0);
            assertEquals(11,gapRows);
        }
    }

    private String text(XMLSlideShow deck,int index) {
        return deck.getSlides().get(index).getShapes().stream().filter(XSLFTextShape.class::isInstance)
                .map(s->((XSLFTextShape)s).getText()).collect(java.util.stream.Collectors.joining(" "));
    }
}
