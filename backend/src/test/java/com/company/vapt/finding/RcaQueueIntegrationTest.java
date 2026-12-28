package com.company.vapt.finding;

import com.company.vapt.common.exception.ConflictException;
import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.finding.service.FindingWorkflowService;
import com.company.vapt.finding.service.FindingWorkspaceService;
import com.company.vapt.finding.repository.FindingReadRepository.CoverageQuery;
import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.entity.ReportSection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class RcaQueueIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired FindingWorkflowService workflow;
    @Autowired FindingWorkspaceService workspace;
    @Autowired com.company.vapt.finding.repository.FindingReadRepository reads;

    private void verifyPublishedCoverage() {
        var scoped=workspace.coverage("internal-va",user(OWNER),null,null,null,null,null,null,null);
        assertThat(reads.coverage("internal_va",true,null,null,null,null,null,null,null,null)).isEqualTo(scoped);
    }
    @Autowired ImportBatchRepository batches;
    private final UUID finding = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
    private static final String OWNER="rca.owner@transunion.com", CM5="rca.cm5@transunion.com", CM6="rca.cm6@transunion.com";

    private TestingAuthenticationToken user(String email) {
        return new TestingAuthenticationToken(email, "", "ROLE_USER");
    }

    @BeforeEach
    void setup() {
        for (String email : new String[]{OWNER, CM5, CM6, "rca.other@transunion.com"})
            jdbc.update("insert into app_user(email,password_hash,full_name,role,created_at,updated_at) values (?,'unused',?,'USER',now(),now())",
                    email, email.equals(CM5) ? "RCA Reviewer" : email);
        var type = ReportType.internal_va;
        var section = new ReportSection(type.name(), type.getDisplayName(), type.getDescription(), type.getReconciliationType(), true);
        UUID id=UUID.randomUUID();
        var batch = new ImportBatch(id, section, new SourceFile(id, "rca.csv", "stored/rca.csv", 10, "text/csv","csv",
                id.toString().replace("-", "").repeat(2), "synthetic-test"));
        batch.setStatus(ImportStatus.COMMITTED);
        batch.setReportDate(LocalDate.now());
        batches.save(batch);
        jdbc.update("""
                insert into internal_va_finding(id,uid,owner_email,cm5,cm6,lifecycle_state,created_at,updated_at)
                values (?,'RCA-1',?,'RCA Reviewer',?,'CLOSED',now(),now())
                """, finding, OWNER, CM6);
        jdbc.update("""
                insert into internal_va_reconciliation(id,finding_id,batch_id,event_type,occurred_at)
                values (?,?,?,'REOPENED',now()-interval '7 days'),(?,?,?,'REOPENED',now())
                """, first, finding,id,second,finding,id);
    }

    private UUID submit(UUID event) {
        return workflow.submitRca(finding, event, "Regressed", "Patch", "Add regression test", LocalDate.now(), user(OWNER)).id();
    }

    @Test void earlierReopenRemainsAssignedEvenAfterClosureAndAnotherRepeat() {
        assertThat(workflow.rcaQueue("internal-va", user(OWNER),0,false))
                .extracting(t -> t.reopenEventId()).containsExactly(first,second);
        assertThat(workflow.rcaQueue("internal-va", user("rca.other@transunion.com"),0,false)).isEmpty();
        UUID id = submit(first);
        assertThat(workflow.rcaQueue("internal-va",user(CM5),0,true)).singleElement()
                .satisfies(task -> assertThat(task.canReview()).isTrue());
        assertThat(workflow.rcaQueue("internal-va",user(CM6),0,true)).isEmpty();
        workflow.reviewRca(finding,id,false,"Clarify why it recurred",user(CM5));
        UUID revised = submit(first);
        workflow.reviewRca(finding,revised,true,null,user(CM5));
        assertThat(workflow.rcaQueue("internal-va",user(OWNER),0,false)).extracting(t -> t.reopenEventId()).containsExactly(second);
        assertThatThrownBy(() -> workflow.reviewRca(finding,revised,true,null,user(CM5))).isInstanceOf(ConflictException.class);
    }

    @Test void cm6MaySeeTheFindingButCannotDecide() {
        UUID id = submit(first);
        assertThatThrownBy(() -> workflow.reviewRca(finding,id,true,null,user(CM6))).isInstanceOf(AccessDeniedException.class);
    }

    @Test void submitterCannotApproveEvenAfterReassignmentToCm5() {
        UUID id = submit(first);
        jdbc.update("update internal_va_finding set cm5=? where id=?",OWNER,finding);
        assertThatThrownBy(() -> workflow.reviewRca(finding,id,true,null,user(OWNER))).isInstanceOf(AccessDeniedException.class);
    }

    @Test void rejectsDuplicateAndAmbiguousCm5Names() {
        submit(first);
        jdbc.update("update app_user set full_name='RCA Reviewer' where email=?",CM6);
        assertThat(workflow.rcaQueue("internal-va",user(CM5),0,true)).isEmpty();
        assertThatThrownBy(() -> submit(first)).isInstanceOf(ValidationException.class);
    }

    @Test void rejectsPastTargetAndRequiresPairedUpdates() {
        var yesterday=com.company.vapt.common.time.TimezoneUtils.currentDate().minusDays(1);
        assertThatThrownBy(()->workflow.submitRca(finding,first,"Cause","Patch","Tests",yesterday,user(OWNER)))
            .isInstanceOf(com.company.vapt.common.exception.ValidationException.class);
        jdbc.update("update internal_va_finding set lifecycle_state='OPEN' where id=?",finding);
        for (String action : new String[]{"REMEDIATED", "", "REMEDIATION_DATE"}) {
            assertThatThrownBy(()->workflow.updateRemediation(finding,action,
                action.equals("REMEDIATION_DATE")?yesterday:null,null,action.equals("REMEDIATED")?" ":"Note",UUID.randomUUID(),user(OWNER)))
                .isInstanceOf(com.company.vapt.common.exception.ValidationException.class);
        }
        assertThat(jdbc.queryForObject("select count(*) from internal_va_comment where finding_id=?",Long.class,finding)).isZero();
    }

    @Test void weeklyCoverageAndDrillDownRespectScopeReopeningAndClosure() {
        var q = new CoverageQuery(null,null,null,null,null,null,null);
        var closed = workspace.coverage("internal-va",user(OWNER),null,null,null,null,null,null,null).getFirst();
        assertThat(closed.outstandingRca()).isEqualTo(2);
        assertThat(closed.open()).isZero();
        jdbc.queryForList("select refresh_dashboard_models('internal_va')");
        verifyPublishedCoverage();
        jdbc.update("update internal_va_finding set lifecycle_state='OPEN',application_name='Portal' where id=?",finding);
        jdbc.update("""
                insert into internal_va_remediation_action(id,finding_id,action_type,selected_date,actor_user_id,created_at)
                values (?,?,'REMEDIATION_DATE',current_date-2,'1',now()-interval '1 day')
                """, UUID.randomUUID(),finding);
        var reopened = workspace.coverage("internal-va",user(OWNER),null,null,null,null,null,null,null).getFirst();
        jdbc.queryForList("select refresh_dashboard_models('internal_va')");
        verifyPublishedCoverage();
        assertThat(reopened.pending()).isOne();
        assertThat(reopened.stale()).isOne();
        assertThat(reopened.overdue()).isZero();
        assertThat(reopened.lastResponse()).isNull();
        assertThat(workflow.coverageFindings("internal-va",user(CM5),q,OWNER,OWNER,"Portal","stale",0))
                .extracting(row -> row.identityKey()).containsExactly("RCA-1");
        assertThat(workflow.coverageFindings("internal-va",user("rca.other@transunion.com"),q,OWNER,OWNER,"Portal","stale",0)).isEmpty();
        jdbc.update("update internal_va_remediation_action set created_at=now() where finding_id=?",finding);
        var responded = workspace.coverage("internal-va",user(OWNER),null,null,null,null,null,null,null).getFirst();
        verifyPublishedCoverage();
        assertThat(responded.pending()).isZero();
        assertThat(responded.stale()).isZero();
        assertThat(responded.overdue()).isOne();
        assertThat(responded.lastResponse()).isNotNull();
    }
}
