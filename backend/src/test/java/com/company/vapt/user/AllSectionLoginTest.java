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

@SpringBootTest(properties={"vapt.security.allowed-email-domain=example.test","vapt.mail.enabled=false",
        "vapt.storage.root-dir=./target/owner-flow"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AllSectionLoginTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired CmdbManagementService cmdb;
    @Autowired ImportJobWorker worker;
    static final String ADMIN=BootstrapAdminRunner.BOOTSTRAP_ADMIN_EMAIL;

    @SuppressWarnings("unchecked")
    void inventory(String key,String csv) {
        var draft=cmdb.beginUpload(key,new MockMultipartFile("file",key+".csv","text/csv",csv.getBytes()),ADMIN);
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
                    +"web02,10.20.30.41,web02.example.test,Finance,Production,Bob,APP-2,Web Two,Yes\n").replace("10.20.30.", "10.20."+group+".").replace("web0",key+"0"));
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

    @ParameterizedTest @EnumSource(ReportType.class)
    void publishAndVerifyScope(ReportType type) throws Exception {
        String base="/api/reports/"+type;
        var admin=login(ADMIN,"test-admin-secret-pass","ADMIN");
        String csv=type==ReportType.appsec_findings_pt
                ? "Record Id,Primary Owner,Title,Severity\nREC-A,Alice,First,High\nREC-B,Bob,Second,Low\n"
                : "UID,Targets,Display Name,Risk Rating,Hostname,Severity\nREC-A,10.20.30.40,First,High,web01,High\nREC-B,10.20.30.41,Second,Low,web02,Low\n";
        if(type==ReportType.internal_va) csv=csv.replace("10.20.30.","10.20.10.");
        if(type==ReportType.verizon_network_pt) csv=csv.replace("10.20.30.","10.20.20.");
        mvc.perform(multipart(base+"/imports").file(new MockMultipartFile("file",type+".csv","text/csv",csv.getBytes()))
                .param("completeSnapshot","true").session(admin).with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("RECEIVED"));
        worker.dispatchNext();
        assertEquals("COMMITTED",db.queryForObject("select status from import_"+type+"_batch",String.class));
        mvc.perform(get(base+"/data").session(admin)).andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(2));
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
}
