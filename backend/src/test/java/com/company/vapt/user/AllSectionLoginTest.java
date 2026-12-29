package com.company.vapt.user;

import com.company.vapt.cmdb.service.CmdbManagementService;
import com.company.vapt.ingestion.service.ImportJobWorker;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.user.service.BootstrapAdminRunner;
import java.util.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
@SpringBootTest(properties={"vapt.cmdb.refresh-enabled=false","vapt.security.allowed-email-domain=example.test","vapt.mail.enabled=false",
        "vapt.storage.root-dir=./target/owner-flow"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AllSectionLoginTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired com.company.vapt.finding.repository.ReportFindingRepository reportFindings;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired com.company.vapt.finding.service.ExecutiveSnapshotService snapshots;
    @Autowired com.company.vapt.cmdb.service.CmdbRefreshWorker refresh;
    @Autowired com.company.vapt.cmdb.service.CmdbRefreshQueue queue;

    @org.junit.jupiter.api.Test @org.junit.jupiter.api.Order(2)
    void refreshAndUndo() throws Exception {
        var admin=login(ADMIN,"test-admin-secret-pass","ADMIN");
        var alice=login("alice@example.test",activateIfPending("alice@example.test",admin),"USER");
        String data="/api/reports/internal_va/data";
        String owner="select owner_email from internal_va_finding where uid='REC-A'";
        assertEquals("QUEUED",queue.latest().get("status"));
        long job=((Number)queue.latest().get("id")).longValue();
        mvc.perform(get("/api/admin/cmdb/refresh").session(alice)).andExpect(status().isForbidden());
        UUID finding=db.queryForObject("select id from internal_va_finding where uid='REC-A'",UUID.class);
        var before=java.time.Instant.now();
        String edit="/api/findings/"+finding+"/remediation";
        String body="""
                {"action":"REMEDIATION_DATE","selectedDate":"%s","comment":"Concurrent maintenance","commentKey":"%s"}
                """.formatted(java.time.LocalDate.now().plusDays(12),UUID.randomUUID());
        // Hold the real shared workflow lock and leave the edit uncommitted while the worker prepares.
        try(var pool=java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var pending=new org.springframework.transaction.support.TransactionTemplate(transactions).execute(status->{
                try {
                    mvc.perform(post(edit).session(alice).with(csrf()).contentType("application/json").content(body))
                        .andExpect(status().isOk());
                    var future=pool.submit(refresh::dispatchNext);
                    long limit=System.nanoTime()+java.time.Duration.ofSeconds(20).toNanos();
                    while(!"Publishing mappings".equals(queue.latest().get("current_section")) && !future.isDone() && System.nanoTime()<limit)
                        Thread.sleep(25);
                    assertFalse(future.isDone());
                    assertEquals("Publishing mappings",queue.latest().get("current_section"));
                    assertEquals("alice@example.test",db.queryForObject(owner,String.class));
                    return future;
                } catch(Exception ex) {throw new IllegalStateException(ex);}
            });
            pending.get(30,java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals("COMPLETED",queue.latest().get("status"));
        assertTrue(historical(admin,before).owners().stream()
                .anyMatch(o->o.name().equals("alice@example.test")));
        assertEquals(1,db.queryForObject("select (reports->'internal_va'->>'identified')::int from cmdb_refresh where id=?",Integer.class,job));
        var after=java.time.Instant.now();
        mvc.perform(post(edit).session(alice).with(csrf()).contentType("application/json").content(body))
                .andExpect(status().isNotFound());
        assertEquals("bobby@example.test",db.queryForObject(owner,String.class));
        mvc.perform(get(data).session(alice)).andExpect(jsonPath("$.data.totalElements").value(0));
        mvc.perform(post("/api/admin/cmdb/refresh/"+job+"/rollback").session(admin).with(csrf())).andExpect(status().isOk());
        refresh.dispatchNext();
        assertEquals("ROLLED_BACK",queue.latest().get("status"));
        assertTrue(historical(admin,after).owners().stream()
                .anyMatch(o->o.name().equals("bobby@example.test")));
        assertEquals(2,reportFindings.mappingHistory("internal_va",finding).size());
        assertEquals(1,db.queryForObject("select count(*) from internal_va_comment where finding_id=? and comment_text='Concurrent maintenance'",Integer.class,finding));
        assertEquals(1,db.queryForObject("select count(*) from internal_va_remediation_action where finding_id=?",Integer.class,finding));
        assertEquals("alice@example.test",db.queryForObject(owner,String.class));
        mvc.perform(get(data).session(alice)).andExpect(jsonPath("$.data.totalElements").value(1));
        inventory("OWNER_EMAIL_MAPPING","Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org,newlead@example.test,Six\nSix,senior@example.test,,,\nBob,bobby@example.test,,,\n",java.time.LocalDate.now());
        long second=((Number)queue.latest().get("id")).longValue();
        // Force the last report to reject the update and prove earlier report writes are also undone.
        db.execute("alter table wiz_va_finding add constraint test_refresh_failure check(cm5<>'newlead@example.test') not valid");
        try {
            refresh.dispatchNext();
            assertEquals("FAILED",queue.latest().get("status"));
            for(ReportType t:ReportType.values())
                assertEquals(0,db.queryForObject("select count(*) from "+t+"_finding where cm5='newlead@example.test'",Integer.class));
        } finally {db.execute("alter table wiz_va_finding drop constraint test_refresh_failure");}
        mvc.perform(post("/api/admin/cmdb/refresh/"+second+"/retry").session(admin).with(csrf())).andExpect(status().isOk());
        refresh.dispatchNext();
        assertEquals("COMPLETED",queue.latest().get("status"));
        for(ReportType type:ReportType.values()) {
            String sql="select cm5 from "+type+"_finding where "+type.getIdentityColumn()+"='REC-A'";
            assertEquals("newlead@example.test",db.queryForObject(sql,String.class),type.name());
        }
        assertEquals(6,db.queryForObject("select count(*) from cmdb_mapping_delta where job_id=?",Integer.class,queue.latest().get("id")));
    }
    private com.company.vapt.finding.service.ExecutiveSnapshotService.Overview historical(MockHttpSession admin,java.time.Instant at) {
        var context=(org.springframework.security.core.context.SecurityContext)admin.getAttribute("SPRING_SECURITY_CONTEXT");
        org.springframework.security.core.context.SecurityContextHolder.setContext(context);
        try{return snapshots.read(null,null,ReportType.internal_va,null,at).overview();}
        finally{org.springframework.security.core.context.SecurityContextHolder.clearContext();}
    }
    @Autowired CmdbManagementService cmdb;
    @Autowired ImportJobWorker worker;
    static final String ADMIN=BootstrapAdminRunner.BOOTSTRAP_ADMIN_EMAIL;

    void inventory(String key,String csv) { inventory(key,csv,java.time.LocalDate.now().minusDays(1)); }

    @SuppressWarnings("unchecked")
    void inventory(String key,String csv,java.time.LocalDate effectiveDate) {
        var draft=cmdb.beginUpload(key,new MockMultipartFile("file",key+".csv","text/csv",csv.getBytes()),effectiveDate,ADMIN);
        var candidate=((List<Map<String,Object>>)draft.get("candidates")).getFirst();
        var ready=cmdb.confirm(UUID.fromString(draft.get("id").toString()),
                ((Number)candidate.get("sheetIndex")).intValue(),((Number)candidate.get("headerRow")).intValue(),
                (Map<String,Integer>)candidate.get("suggestedMapping"),ADMIN);
        assertEquals("READY",ready.get("status"));
    }

    @BeforeAll void setup() {
        inventory("OWNER_EMAIL_MAPPING","Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org,Five,Six\nFive,lead@example.test,,,\nSix,senior@example.test,,,\nBob,bobby@example.test,,,\n");
        for (String key:List.of("SERVER","NETWORK","GCP")) {
            String group=key.equals("SERVER")?"10":key.equals("NETWORK")?"20":"30";
            inventory(key,("Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\n"
                    +"web01,10.20.30.40,web01.example.test,Portal,Production,Alice,APP-1,Web One,Yes\n"
                    +"web02,10.20.30.41,web02.example.test,Finance,Production,Bob,APP-2,Web Two,Yes\n").replace("10.20.30.", "10.20."+group+".").replace("web0",key+"0").replace(key+"01","cPc-"+key+"01"));
        }
        inventory("APPLICATION_INVENTORY","ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-1,One,Two\nAPP-2,Three,Four\n");
    }

    MockHttpSession login(String email,String password,String role) throws Exception {
        var result=mvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{\"email\":\""+email+"\",\"password\":\""+password+"\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.role").value(role)).andReturn();
        return (MockHttpSession)result.getRequest().getSession(false);
    }

    private String activateIfPending(String email, MockHttpSession admin) throws Exception {
        var id=db.queryForObject("select id from app_user where email=? and role='USER'",Long.class,email);
        String password="LocalFixture!84"+email.substring(0,3);
        if ("PENDING".equals(db.queryForObject("select status from app_user where id=?",String.class,id))) {
            var issued=mvc.perform(post("/api/admin/users/"+id+"/activation").session(admin).with(csrf()))
                    .andExpect(status().isOk()).andReturn();
            String link=com.jayway.jsonpath.JsonPath.read(issued.getResponse().getContentAsString(),"$.data.activationPath");
            String token=link.substring(link.indexOf("token=")+6);
            mvc.perform(post("/api/auth/activate").with(csrf()).contentType("application/json")
                    .content("{\"token\":\""+token+"\",\"password\":\""+password+"\"}"))
                    .andExpect(status().isOk());
        }
        return password;
    }

    @org.junit.jupiter.api.Order(1)
    @ParameterizedTest @EnumSource(ReportType.class)
    void publishAndVerifyScope(ReportType type) throws Exception {
        String base="/api/reports/"+type;
        var admin=login(ADMIN,"test-admin-secret-pass","ADMIN");
        String csv=type==ReportType.appsec_findings_pt
                ? "Record Id,Primary Owner,Title,Severity\nREC-A,Alice,First,High\nREC-B,Bob,Second,Low\n"
                : "UID,Targets,Display Name,Risk Rating,Hostname,Severity\nREC-A,10.20.30.40,First,High,web01,High\nREC-B,10.20.30.41,Second,Low,web02,Low\n";
        if(type!=ReportType.appsec_findings_pt) csv=csv.replace(",Second,",",LMUM-display-only,");
        if(type==ReportType.internal_va) {
            csv=csv.replace("10.20.30.","10.20.10.")
                    + "REC-C,AUTO-host,Regular finding,Low,nocmdb,Low\n"
                    + "REC-D,unmapped, LMUM-device,Low,nocmdb,Low\n";
        }
        if(type==ReportType.verizon_network_pt) csv=csv.replace("10.20.30.","10.20.20.");
        if(type==ReportType.internal_va) csv=csv.replace("10.20.10.40","cPc-SERVER01");
        if(type==ReportType.gcp_va) csv=csv.replace("10.20.30.40","cPc-GCP01");
        mvc.perform(multipart(base+"/imports").file(new MockMultipartFile("file",type+".csv","text/csv",csv.getBytes()))
                .param("completeSnapshot","true").session(admin).with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED"));
        worker.dispatchNext();
        assertEquals("COMMITTED",db.queryForObject("select status from import_"+type+"_batch",String.class));
        mvc.perform(get(base+"/data").session(admin)).andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(type==ReportType.internal_va?4:2));
        if(type==ReportType.internal_va) {
            assertEquals("EUC",db.queryForObject("select asset from internal_va_finding where uid='REC-A'",String.class));
            assertEquals("Server",db.queryForObject("select asset from internal_va_finding where uid='REC-B'",String.class));
        }
        assertEquals(0,db.queryForObject("select count(*) from pg_indexes where schemaname=current_schema() and indexname in (?,?,?,?,?)",
                Integer.class,"idx_"+type+"_finding_state","idx_"+type+"_recon_batch_type",
                "idx_"+type+"_presence_lookup_perf","idx_"+type+"_change_finding_batch",
                "idx_"+type+(type==ReportType.appsec_findings_pt?"_finding_rec_hash_v5":"_finding_uid_hash_v5")));
        if(type==ReportType.internal_va) {
            assertEquals("EUC",db.queryForObject("select asset from internal_va_finding where uid='REC-C'",String.class));
            assertEquals("Unidentified",db.queryForObject("select asset from internal_va_finding where uid='REC-D'",String.class));
        } else {
            assertEquals(0,db.queryForObject("select count(*) from "+type+"_finding where asset='EUC'",Integer.class));
        }
        if(type==ReportType.internal_va) {
            // A different server owner becomes active after publication. Published access remains pinned.
            inventory("SERVER","Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\n"
                    +"cPc-SERVER01,10.20.10.40,cPc-SERVER01.example.test,Portal,Production,Bob,APP-1,Web One,Yes\n"
                    +"AUTO-host,10.20.10.42,AUTO-host.example.test,Recovered,Production,Bob,APP-2,Found,No\n",
                    java.time.LocalDate.now());
            assertEquals("alice@example.test",db.queryForObject("select owner_email from internal_va_finding where uid='REC-A'",String.class));
        }
        for(String name:List.of("alice","lead","senior","bobby")) {
            String email=name+"@example.test";
            var user=login(email,activateIfPending(email,admin),"USER");
            String body=mvc.perform(get(base+"/data").session(user)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalElements").value(1)).andReturn().getResponse().getContentAsString();
            assertTrue(body.contains(name.equals("bobby")?"REC-B":"REC-A"));
            assertFalse(body.contains(name.equals("bobby")?"REC-A":"REC-B"));
            mvc.perform(get(base+"/dashboard/summary").session(user)).andExpect(status().isOk());
            mvc.perform(get(base+"/imports").session(user)).andExpect(status().isForbidden());
        }
    }

    @Autowired com.company.vapt.finding.service.ReportExportService excel;

    @ParameterizedTest @EnumSource(ReportType.class) @org.junit.jupiter.api.Order(3)
    void exportsCurrentWorkflowForAdminAndMappedOwner(ReportType type) throws Exception {
        var admin=login(ADMIN,"test-admin-secret-pass","ADMIN");
        String owner="alice@example.test";
        var user=login(owner,activateIfPending(owner,admin),"USER");
        var id=db.queryForObject("select id from "+type+"_finding where "+type.getIdentityColumn()+"='REC-A'",UUID.class);
        var date=java.time.LocalDate.now().plusDays(15);
        var json = new tools.jackson.databind.ObjectMapper();
        String path="/api/findings/"+id+"/remediation";
        for(String action:List.of("REMEDIATION_DATE","REMEDIATED")) {
            var version=mvc.perform(get(path+"/version").session(user)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray();
            var body=new HashMap<String,Object>();
            body.put("expectedActionId",json.readTree(version).path("data").asString(null));
            body.put("action",action);
            body.put("comment",type+" "+action);
            body.put("commentKey",UUID.randomUUID());
            if(action.equals("REMEDIATION_DATE")) body.put("selectedDate",date.toString());
            mvc.perform(post(path).session(user).with(csrf())
                    .contentType("application/json").content(json.writeValueAsString(body)))
                    .andExpect(status().isOk());
        }
        var filters=new com.company.vapt.finding.service.ReportExportService.Filters(null,null,null,null,null,null,null,null,null,null);
        for(boolean all:List.of(true,false)) {
            var auth=new org.springframework.security.authentication.TestingAuthenticationToken(
                    all?ADMIN:owner, "", all?"ROLE_ADMIN":"ROLE_USER");
            var buffer=new java.io.ByteArrayOutputStream();
            excel.writeExcel(type.name(),auth,filters,buffer);
            try(var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(buffer.toByteArray()))) {
                var sheet=workbook.getSheet("Data");
                var columns=new HashMap<String,Integer>();
                sheet.getRow(0).forEach(cell->columns.put(cell.getStringCellValue(),cell.getColumnIndex()));
                assertEquals(all?(type==ReportType.internal_va?4:2):1,sheet.getLastRowNum());
                int uid=columns.get(type==ReportType.appsec_findings_pt?"Record Id":"UID");
                var row=java.util.stream.StreamSupport.stream(sheet.spliterator(),false)
                        .filter(r->"REC-A".equals(r.getCell(uid).getStringCellValue())).findFirst().orElseThrow();
                assertEquals("REMEDIATED",row.getCell(columns.get("Remediation Status")).getStringCellValue());
                assertEquals(date.toString(),row.getCell(columns.get("Remediation Date")).getStringCellValue());
                assertEquals(type+" REMEDIATED",row.getCell(columns.get("Comment")).getStringCellValue());
                assertEquals(owner,row.getCell(columns.get("Comment By")).getStringCellValue());
                assertNotNull(java.time.Instant.parse(row.getCell(columns.get("Comment At")).getStringCellValue()));
            }
        }
    }
}
