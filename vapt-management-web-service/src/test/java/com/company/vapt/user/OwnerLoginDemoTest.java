package com.company.vapt.user;

import com.company.vapt.user.service.UserScopeService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.DEFINED_PORT, properties={
        "server.address=127.0.0.1","server.port=${VAPT_DEMO_PORT:0}",
        "vapt.security.allowed-email-domain=example.test","vapt.mail.enabled=false"})
@ActiveProfiles("test")
class OwnerLoginDemoTest {
    @Autowired UserScopeService users;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    @org.springframework.boot.test.context.TestConfiguration
    static class Demo {
        @Autowired JdbcTemplate jdbc;
        @Autowired PasswordEncoder encoder;

        // Only included on the test classpath, within this disposable test context.
        @EventListener
        public void onOwner(UserScopeService.MappedOwnerCreated owner) {
            String email = owner.email();
            if (!email.endsWith("@example.test") || email.indexOf('@') < 3) return;
            jdbc.update("update app_user set password_hash=?,status='ACTIVE' where id=? and role='USER' and status='PENDING'",
                    encoder.encode(email.substring(0,3)+"123"),owner.id());
        }
    }

    @Test void importedOwnersCanSignInLocally() throws Exception {
        String email="manisha@example.test";
        assertEquals(2,users.provisionMappedOwnerUsers(List.of(" MANISHA@example.test ", "ab@example.test","outside@example.org")));
        String hash=jdbc.queryForObject("select password_hash from app_user where email=? and status='ACTIVE'",String.class,email);
        assertTrue(encoder.matches("man123",hash));
        assertEquals("PENDING",jdbc.queryForObject("select status from app_user where email='ab@example.test'",String.class));
        assertEquals(0,users.provisionMappedOwnerUsers(List.of(email)));
        assertEquals(hash,jdbc.queryForObject("select password_hash from app_user where email=?",String.class,email));
        jdbc.update("""
            insert into internal_va_finding(id,uid,lifecycle_state,created_at,updated_at,owner_email,
                application_name,ip_address,risk_rating,app_tag)
            select gen_random_uuid(),'demo-'||i,'OPEN',now(),now(),
                case when i<=2 then 'manisha@example.test' else 'other@example.test' end,
                case when i<=2 then 'Portal' else 'Finance' end,'10.1.1.'||i,
                case when i=1 then 'Low' else 'High' end,'Finding '||i
            from generate_series(1,4) i
            """);
        jdbc.queryForList("select refresh_dashboard_models('internal_va')");
        if (System.getenv("VAPT_DEMO_PORT") == null) return;
        System.out.println("OWNER_DEMO_READY");
        for(int i=0;i<900 && !Files.exists(Path.of("target/stop-demo"));i++) TimeUnit.SECONDS.sleep(1);
    }
}
