package com.company.vapt.user.service;

import com.company.vapt.report.domain.ReportType;
import com.company.vapt.user.controller.OwnerDirectoryController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.security.cert.X509Certificate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DeliveryIntegrationTest {
    @Autowired JdbcTemplate db;
    @Autowired UserScopeService scopes;
    @Autowired AuthenticationService auth;
    @Autowired OwnerDirectoryController directory;
    Long account(String name) {
        return db.queryForObject("insert into app_user(email,password_hash,full_name,role,status,created_at,updated_at) values (?,'unused',?,'USER','ACTIVE',now(),now()) returning id",
                Long.class,name+"@transunion.com",name);
    }

    @Test @WithMockUser(roles="ADMIN")
    void scopeAndMailAreCheckedAgainAfterReassignment() throws Exception {
        var owner=account("delivery.owner");
        var cm5=account("delivery.cm5");
        var cm6=account("delivery.cm6");
        var plan=account("delivery.plan");
        UUID id=UUID.randomUUID(), batch=UUID.randomUUID();
        db.update("insert into import_appsec_findings_pt_batch(id,file_name,stored_path,file_hash,file_size,status,complete_snapshot,is_active,uploaded_by,created_at,completed_at,report_date) values (?,'scan.csv','test',?,123,'COMMITTED',true,true,'1',now(),now(),current_date)",batch,batch.toString());
        db.update("""
                insert into appsec_findings_pt_finding(id,record_id,owner_email,owned_by,cm5,cm6,plan_application_owner_1,lifecycle_state,created_at,updated_at)
                values (?,'delivery-test','delivery.owner@transunion.com','Delivery Owner','Delivery.CM5','delivery.cm6@transunion.com',
                'delivery.plan@transunion.com','OPEN',now(),now())
                """,id);
        var type=ReportType.appsec_findings_pt;
        for(long user:List.of(owner,cm5,cm6)) assertThat(scopes.hasFindingAccess(user,type.name(),id)).isTrue();
        assertThat(scopes.hasFindingAccess(plan,type.name(),id)).isFalse();
        assertThat(directory.owners("delivery.owner",0)).isNotNull();
        OutlookDelivery mail=mock(OutlookDelivery.class);
        var worker=new ReportNoticeWorker(db,mail,"https://reports.example.test");
        var task=new ReportNoticeWorker.Work(batch,type,0,"PUBLISHED",1);
        assertThat(worker.process(task)).isEqualTo("EXPANDED");
        assertThat(worker.process(task)).isEqualTo("UNMAPPED");
        assertThat(db.queryForList("select recipient_id from report_notice where batch_id=?",Long.class,batch))
                .containsExactlyInAnyOrder(owner,cm5,cm6);
        assertThat(db.queryForObject("select count(*) from report_notice where batch_id=?",Integer.class,batch)).isEqualTo(3);
        db.update("update appsec_findings_pt_finding set cm6=null where id=?",id);
        worker.drain();
        verify(mail,times(2)).send(anyString(),anyString(),contains("appsec-findings-pt"));
        verify(mail,never()).send(eq("delivery.cm6@transunion.com"),anyString(),anyString());
        db.update("update app_user set full_name='Delivery.CM5' where id=?",plan);
        assertThat(scopes.hasFindingAccess(cm5,type.name(),id)).isFalse();
    }

    @Test void certificateRequiresTlsAndSingleEmail() throws Exception {
        account("delivery.cert");
        var request=new MockHttpServletRequest();
        request.addHeader("X-Remote-User","delivery.cert@transunion.com");
        assertThatThrownBy(()->auth.certificateLogin(request)).hasMessageContaining("certificate");
        var cert=mock(X509Certificate.class);
        when(cert.getSubjectAlternativeNames()).thenReturn(List.of(List.of(1,"delivery.cert@transunion.com")));
        request.setAttribute("jakarta.servlet.request.X509Certificate",new X509Certificate[]{cert});
        assertThatThrownBy(()->auth.certificateLogin(request)).hasMessageContaining("certificate");
        request.setSecure(true);
        assertThat(auth.certificateLogin(request).getEmail()).isEqualTo("delivery.cert@transunion.com");
    }
}
