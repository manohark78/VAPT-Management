package com.company.vapt.ingestion;

import com.company.vapt.cmdb.service.CmdbManagementService;
import com.company.vapt.common.exception.ConflictException;
import com.company.vapt.ingestion.service.ImportJobWorker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Use real commits on separate connections. A test transaction would hide competing uploads.
@SpringBootTest(properties = {"vapt.storage.root-dir=./target/concurrent-import-tests","vapt.reconciliation.batch-size=1"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ConcurrentReportLifecycleTest {
    private static final String ADMIN = "manohar.kaloni@transunion.com";
    private static final String GCP = "/api/reports/gcp-va/imports";
    private static final String HEADER = "UID,Targets,Display Name,Risk Rating,Hostname,Severity\n";
    private static final LocalDate DAY = LocalDate.now().minusDays(3);
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ImportJobWorker worker;
    @Autowired CmdbManagementService cmdbManagementService;

    @FunctionalInterface
    interface Request<T> { T run(int i) throws Exception; }

    private <T> List<T> race(int participants, Request<T> task) throws Exception {
        var gate = new CyclicBarrier(participants);
        try (var pool = Executors.newFixedThreadPool(participants)) {
            List<Future<T>> answers = new ArrayList<>();
            for (int i=0; i<participants; i++) {
                int index = i;
                answers.add(pool.submit(() -> {
                    gate.await(30, TimeUnit.SECONDS);
                    return task.run(index);
                }));
            }
            List<T> results = new ArrayList<>();
            for (var answer : answers) results.add(answer.get(90, TimeUnit.SECONDS));
            return results;
        }
    }

    private MvcResult upload(String endpoint, LocalDate day, boolean complete, String rows) throws Exception {
        return mvc.perform(multipart(endpoint)
                .file(new MockMultipartFile("file","test.csv","text/csv",(HEADER+rows).getBytes(UTF_8)))
                .param("reportDate",day.toString()).param("completeSnapshot",Boolean.toString(complete))
                .with(user(ADMIN).roles("ADMIN")).with(csrf())).andReturn();
    }

    private String row(String id,String title) {
        return id + ",gcp01," + title + ",High,gcp01,HIGH\n";
    }

    private int status(MvcResult result) { return result.getResponse().getStatus(); }

    private UUID accepted(MvcResult result) throws Exception {
        assertEquals(202,status(result),result.getResponse().getContentAsString());
        return UUID.fromString(com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(),"$.data.id"));
    }

    private MvcResult act(UUID id, String action) throws Exception {
        return mvc.perform(post(GCP+"/"+id+"/"+action)
                .contentType("application/json").content("{\"reason\":\"Reviewed test files\"}")
                .with(user(ADMIN).roles("ADMIN")).with(csrf())).andReturn();
    }

    private void check(UUID id, String expected) {
        assertEquals(expected,jdbc.queryForObject("select status from import_gcp_va_batch where id=?",String.class,id));
    }

    private UUID process(LocalDate date,boolean complete,String data,String outcome) throws Exception {
        UUID id=accepted(upload(GCP,date,complete,data));
        worker.dispatchNext();
        check(id,outcome);
        return id;
    }

    private void verifyOpen(String... ids) {
        assertEquals(List.of(ids),jdbc.queryForList("select uid from gcp_va_finding where lifecycle_state='OPEN' order by uid",String.class));
    }

    @Test
    void competingUploadsReviewsRollbackAndSameDateReplay() throws Exception {
        var competing = race(6,i -> upload(GCP, DAY, false, row("race-"+i,"Concurrent upload")));
        List<Integer> codes=competing.stream().map(this::status).toList();
        System.out.println("WORKFLOW_CHECK simultaneous uploads="+codes);
        assertEquals(1,Collections.frequency(codes,202));
        assertEquals(5, Collections.frequency(codes,409), codes.toString());
        var winner=accepted(competing.stream().filter(r->status(r)==202).findFirst().orElseThrow());
        assertEquals(1,jdbc.queryForObject("select count(*) from import_gcp_va_batch",Integer.class));
        assertEquals(200,status(act(winner,"cancel")));
        check(winner,"CANCELLED");

        var finals = race(3,i -> upload(GCP,DAY,true,row("complete-"+i,"Competing full report")));
        var finalCodes = finals.stream().map(this::status).toList();
        assertEquals(1,Collections.frequency(finalCodes,202),finalCodes.toString());
        assertEquals(2,Collections.frequency(finalCodes,409),finalCodes.toString());
        assertEquals(409,status(upload(GCP,DAY,false,row("late","Partial during a queued final"))));
        UUID queuedFinal = accepted(finals.stream().filter(r->status(r)==202).findFirst().orElseThrow());
        assertEquals(200,status(act(queuedFinal,"cancel")));
        System.out.println("WORKFLOW_CHECK full snapshot race="+finalCodes+" late partial blocked");

        var cmdbResults=race(3,i -> {
            var csv="Host,IP Address,Name,Tu_AppName,Environment,OwnedBy,Application ID\nh"+i+",10.0.0.1,Host,Test,Prod,Alice,A1\n";
            try {
                return cmdbManagementService.beginUpload("GCP",
                    new MockMultipartFile("file","inventory.csv","text/csv",csv.getBytes(UTF_8)),ADMIN).get("id").toString();
            } catch (ConflictException ex) { return "busy"; }
        });
        assertEquals(2,Collections.frequency(cmdbResults,"busy"));
        cmdbManagementService.cancel(UUID.fromString(cmdbResults.stream().filter(s->!s.equals("busy")).findFirst().orElseThrow()),ADMIN);
        seedCmdb();
        System.out.println("WORKFLOW_CHECK CMDB one accepted, two busy, cancelled and replaced");

        var separate=race(2,i->upload(i==0?GCP:"/api/reports/internal-va/imports",DAY,false,
                row(i==0?"A":"OTHER","First")));
        var a=accepted(separate.getFirst());
        var other=accepted(separate.getLast());
        worker.dispatchNext();
        worker.dispatchNext();
        check(a,"STAGED_PARTIAL");
        assertEquals("STAGED_PARTIAL",jdbc.queryForObject("select status from import_internal_va_batch where id=?",String.class,other));
        var b=process(DAY,false,row("B","Second")+row("A","Later"),"STAGED_PARTIAL");
        verifyOpen();
        assertEquals(200,status(act(b,"finalize")));
        worker.dispatchNext();
        check(a,"COMMITTED");
        check(b,"MERGED");
        verifyOpen("A","B");
        assertEquals("First",jdbc.queryForObject("select display_name from gcp_va_finding where uid='A'",String.class));
        System.out.println("WORKFLOW_CHECK parallel sections and partial finalization passed");

        LocalDate next=DAY.plusDays(1);
        String part=row("A","Updated")+row("C","Partial");
        String last=row("C","Final")+row("D","New");
        UUID staged=process(next,false,part,"STAGED_PARTIAL");
        UUID replacement=process(next,true,last,"REVIEW_REQUIRED");
        verifyOpen("A","B");
        var decisions=race(2,i->status(act(replacement,"snapshot-review/approve")));
        assertTrue(decisions.containsAll(List.of(202,409)),decisions.toString());
        worker.dispatchNext();
        check(replacement,"COMMITTED");
        check(staged,"MERGED");
        verifyOpen("A","C","D");
        assertEquals("Final",jdbc.queryForObject("select display_name from gcp_va_finding where uid='C'",String.class));
        assertEquals(0,jdbc.queryForObject("select count(*) from gcp_va_stage",Integer.class));
        var rollbacks=race(2,i->status(act(replacement,"rollback")));
        assertEquals(1,Collections.frequency(rollbacks,200),rollbacks.toString());
        assertTrue(rollbacks.contains(409),rollbacks.toString());
        check(replacement,"ROLLED_BACK");
        verifyOpen("A","B");
        assertEquals(a,jdbc.queryForObject("select id from import_gcp_va_batch where is_active",UUID.class));
        assertEquals("First",jdbc.queryForObject("select display_name from gcp_va_finding where uid='A'",String.class));
        assertEquals(0,jdbc.queryForObject("select count(*) from gcp_va_reconciliation_all where batch_id=?",Integer.class,replacement));
        process(next,false,part,"STAGED_PARTIAL");
        UUID retry=process(next,true,last,"REVIEW_REQUIRED");
        assertEquals(202,status(act(retry,"snapshot-review/approve")));
        worker.dispatchNext();
        check(retry,"COMMITTED");
        verifyOpen("A","C","D");
        System.out.println("WORKFLOW_CHECK competing decisions="+decisions+" rollback="+rollbacks+" exact multipart replay passed");

        // Force the second chunk to fail after the first candidate write has committed.
        jdbc.execute("alter table candidate_gcp_va_finding add constraint simulate_interruption check (uid <> 'E')");
        UUID paused = process(next.plusDays(1),true,
                row("A","After resume")+row("E","Interrupted")+row("C","Final")+row("D","New"),"RECONCILING");
        verifyOpen("A","C","D");
        assertEquals(retry,jdbc.queryForObject("select id from import_gcp_va_batch where is_active",UUID.class));
        assertEquals("Updated",jdbc.queryForObject("select display_name from gcp_va_finding where uid='A'",String.class));
        assertEquals("After resume",jdbc.queryForObject("select display_name from candidate_gcp_va_finding where uid='A'",String.class));
        jdbc.execute("alter table candidate_gcp_va_finding drop constraint simulate_interruption");
        assertEquals(200,status(act(paused,"reconciliation/retry")));
        worker.dispatchNext();
        check(paused,"COMMITTED");
        verifyOpen("A","C","D","E");
        assertEquals(4,jdbc.queryForObject("select count(*) from gcp_va_batch_presence where batch_id=?",Integer.class,paused));
        assertEquals(0,jdbc.queryForObject("select count(*) from gcp_va_stage",Integer.class));
        assertEquals("After resume",jdbc.queryForObject("select display_name from gcp_va_finding where uid='A'",String.class));
        System.out.println("WORKFLOW_CHECK interrupted after one durable chunk, live snapshot unchanged, resume published once");

    }

    private void seedCmdb() {
        ensureDataset("OWNER_EMAIL_MAPPING", "Preferred Name,Associated's Email,CM4,CM5,CM6\nAlice,alice@example.test,Org4,Org5,Org6\n");
        ensureDataset("SERVER", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\nweb01,10.20.30.40,web01.example.test,TransUnion Portal,Production,Alice,APP-1,Web 01,Yes\n");
        ensureDataset("NETWORK", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\nnet01,10.20.30.41,net01.example.test,TransUnion Network,Production,Alice,APP-1,Net 01,Yes\n");
        ensureDataset("GCP", "Host,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Name,Public Facing Application\ngcp01,10.20.30.42,gcp01.example.test,TransUnion GCP,Production,Alice,APP-1,GCP 01,Yes\n");
        ensureDataset("APPLICATION_INVENTORY", "ApplicationId,Plan Application Owner 1,Plan Application Owner 2\nAPP-1,Owner One,Owner Two\n");
    }

    private void ensureDataset(String key, String csv) {
        if (cmdbManagementService.active(key) != null) return;
        MockMultipartFile file = new MockMultipartFile("file", key.toLowerCase() + ".csv", "text/csv", csv.getBytes());
        var draft = cmdbManagementService.beginUpload(key, file, ADMIN);
        @SuppressWarnings("unchecked") List<java.util.Map<String, Object>> candidates = (List<java.util.Map<String, Object>>) draft.get("candidates");
        java.util.Map<String, Object> candidate = candidates.getFirst();
        @SuppressWarnings("unchecked") java.util.Map<String, Integer> mapping = (java.util.Map<String, Integer>) candidate.get("suggestedMapping");
        var completed = cmdbManagementService.confirm(UUID.fromString(draft.get("id").toString()),
                ((Number) candidate.get("sheetIndex")).intValue(), ((Number) candidate.get("headerRow")).intValue(),
                mapping, ADMIN);
        assertEquals("READY", completed.get("status"));
    }

}
