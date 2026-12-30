package com.company.vapt.user;

import com.company.vapt.VaptApplication;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.user.service.UserScopeService;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit local rehearsal. Never packaged in the application. */
@EnabledIfEnvironmentVariable(named="VAPT_LOCAL_OWNER_PREVIEW", matches="yes")
class LocalOwnerPreviewTest {
    @TestConfiguration
    static class Preview {
        final JdbcTemplate db;
        final PasswordEncoder encoder;
        final Set<String> selected=new HashSet<>();
        Preview(JdbcTemplate db,PasswordEncoder encoder){this.db=db;this.encoder=encoder;}

        @EventListener
        public void created(UserScopeService.MappedOwnerCreated event) {
            if(selected.contains(event.email())) enable(event.email());
        }

        void enable(String email) {
            db.update("""
                update app_user set status='ACTIVE', password_hash=?
                where email=? and role='USER' and status in ('ACTIVE','PENDING')
                and (locked_until is null or locked_until<=now())
                """,encoder.encode(email.substring(0,3)+"123"),email);
        }
    }

    @Test void preview(@TempDir Path temp) throws Exception {
        if(System.getenv("SPRING_PROFILES_ACTIVE")!=null || System.getenv("VAPT_DB_URL")!=null)
            fail("Use a clean shell without external database or profile overrides");
        String requested=System.getenv("VAPT_PREVIEW_USERS");
        boolean samples="samples".equalsIgnoreCase(requested);
        boolean example=samples || (requested!=null && requested.strip().toLowerCase(Locale.ROOT).endsWith("@example.com"));
        String allowed=example?"example.com":System.getenv().getOrDefault("VAPT_ALLOWED_EMAIL_DOMAIN","transunion.com");
        Path source=Path.of("data","embedded-postgres-data").toAbsolutePath().normalize();
        Path copy=temp.resolve("pg");
        assertTrue(Files.isRegularFile(source.resolve("PG_VERSION")),"Run from vapt-management-web-service with the local embedded database");
        assertEquals(source,source.toRealPath(),"Use a local database directory without links");
        Path pid=source.resolve("postmaster.pid");
        assertTrue(Files.notExists(pid),"Stop the local application before copying");
        try(var paths=Files.walk(source)){
            for(Path file:(Iterable<Path>)paths::iterator){
                if(Files.isSymbolicLink(file)||!file.toRealPath().equals(file)) fail("Linked data directories are unsupported");
                Files.copy(file,copy.resolve(source.relativize(file)));
            }
        }
        assertTrue(Files.notExists(pid) && Files.notExists(copy.resolve("postmaster.pid")),"Database started during copy");
        try(var app=new SpringApplicationBuilder(VaptApplication.class,Preview.class).run(
                "--spring.profiles.active=dev","--vapt.security.allowed-email-domain="+allowed,"--server.address=127.0.0.1","--server.port=5182",
                "--server.servlet.session.cookie.name=VAPT_PREVIEW","--vapt.embedded-postgres.port=0",
                "--vapt.embedded-postgres.data-directory="+copy,"--vapt.storage.root-dir="+temp.resolve("uploads"),
                "--vapt.export.storage-dir="+temp.resolve("exports"),"--vapt.mail.enabled=false",
                "--vapt.storage.source-retention-days=0","--vapt.sso.certificate-enabled=false")){
            var preview=app.getBean(Preview.class);
            var db=preview.db;
            assertTrue(Files.isSameFile(copy,Path.of(db.queryForObject("show data_directory",String.class))));
            assertArrayEquals(new String[]{"dev"},app.getEnvironment().getActiveProfiles());
            db.update("delete from spring_session");
            String query=Arrays.stream(ReportType.values()).map(type->
                "select distinct owner_email,cm5,cm6 from "+type.name()+"_finding where lifecycle_state='OPEN'")
                .collect(Collectors.joining(" union all "));
            Set<String> mapped=new TreeSet<>(db.queryForList(
                "select distinct lower(trim(e)) from ("+query+") f cross join lateral (values (owner_email),(cm5),(cm6)) m(e) where position('@' in e)>3",String.class));
            String domain=app.getEnvironment().getRequiredProperty("vapt.security.allowed-email-domain");
            mapped.removeIf(e->!e.endsWith("@"+domain.toLowerCase(Locale.ROOT)));
            System.out.println("Eligible mapped emails in local snapshot: "+mapped.size());
            if(samples){
                assertFalse(mapped.isEmpty(),"No example.com sample owners found");
                requested=String.join(",",mapped);
                System.out.println("Local example.com sample owners: "+requested);
            }
            if(requested==null || requested.isBlank()) return;
            for(String item:requested.split(",")){
                String email=item.strip().toLowerCase(Locale.ROOT);
                assertTrue(email.matches("[^\\s@]{3,}@[^\\s@]+\\.[^\\s@]+") && email.endsWith("@"+domain.toLowerCase(Locale.ROOT)),
                        "Use an eligible email with at least three characters before @");
                preview.selected.add(email);
            }
            var existing=preview.selected.stream().filter(mapped::contains).toList();
            existing.forEach(preview::enable);
            app.getBean(UserScopeService.class).provisionMappedOwnerUsers(existing);
            for(String email:existing){
                var hashes=db.queryForList("select password_hash from app_user where email=? and role='USER' and status='ACTIVE'",String.class,email);
                assertTrue(hashes.size()==1 && preview.encoder.matches(email.substring(0,3)+"123",hashes.getFirst()),
                        "Use mapped, unlocked USER accounts only");
            }
            System.out.println("OWNER_PREVIEW_READY http://127.0.0.1:5182/ — "+existing.size()+" mapped, "
                    +(preview.selected.size()-existing.size())+" waiting for a new import. Expires in 15 minutes.");
            for(int i=0;i<900 && !Files.exists(Path.of("target/stop-owner-preview"));i++) TimeUnit.SECONDS.sleep(1);
        }
    }
}
