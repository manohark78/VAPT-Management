package com.company.vapt.user;

import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.user.domain.AppUser;
import com.company.vapt.user.dto.request.AssignScopeRequest;
import com.company.vapt.user.dto.request.CreateUserRequest;
import com.company.vapt.user.repository.AppUserRepository;
import com.company.vapt.user.service.UserScopeService;
import jakarta.validation.Validator;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class UserScopeAuthorizationTest {
    @Autowired UserScopeService scopes;
    @Autowired AppUserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired Validator validator;

    private Long viewer;
    private UUID finding(String ip, String app) {
        UUID id=UUID.randomUUID();
        jdbc.update("""
                insert into internal_va_finding(id,uid,lifecycle_state,created_at,updated_at,ip_address,application_name)
                values (?,?,'OPEN',now(),now(),?,?)
                """,id,id.toString(),ip,app);
        return id;
    }

    @BeforeEach
    void setUp() {
        viewer=users.saveAndFlush(new AppUser("scope-check@transunion.com","unused","Scope Test","USER","ACTIVE")).getId();
    }

    @Test
    void explicitGrantsUseTheLiveFindingScopePredicate() {
        var ipOnly=finding("10.10.10.1","Other");
        var appOnly=finding("2001:db8::1","Alpha Service");
        var outside=finding("10.20.20.2","Beta Service");
        scopes.assignScope(viewer,new AssignScopeRequest(" 10.10.10.1 ","alpha SERVICE"),"ADMIN");
        assertThat(scopes.hasFindingAccess(viewer,"internal_va",ipOnly)).isTrue();
        assertThat(scopes.hasFindingAccess(viewer,"internal_va",appOnly)).isTrue();
        assertThat(scopes.hasFindingAccess(viewer,"internal_va",outside)).isFalse();
        scopes.assignScope(viewer,new AssignScopeRequest("2001:DB8::1",null),"ADMIN");
        assertThat(scopes.getUserScopes(viewer)).hasSize(2);
    }

    @Test
    void rejectsInvalidUnknownOrWithdrawnTargetsEvenWhenOneFieldIsValid() {
        finding("10.10.10.1","Alpha Service");
        var removed=finding("10.10.10.2","Old Application");
        jdbc.update("update internal_va_finding set lifecycle_state='WITHDRAWN' where id=?",removed);
        for(String ip: new String[]{"10.10.10.999","127.1","host.example","10.10.10.2","10.10.10.3","10.10.10.1/24","2001::db8::1"}) {
            assertThatThrownBy(()->scopes.assignScope(viewer,new AssignScopeRequest(ip,"Alpha Service"),"ADMIN"))
                    .isInstanceOf(ValidationException.class);
        }
        assertThatThrownBy(()->scopes.assignScope(viewer,new AssignScopeRequest("10.10.10.1","Alhpa Service"),"ADMIN"))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(()->scopes.assignScope(viewer,new AssignScopeRequest(" "," "),"ADMIN"))
                .isInstanceOf(ValidationException.class);
        assertThat(scopes.getUserScopes(viewer)).isEmpty();
    }

    @Test
    void acceptsActiveInventoryBeforeFirstFinding() {
        UUID version=UUID.randomUUID();
        jdbc.update("""
                insert into cmdb_import_batch(id,dataset_key,file_name,stored_path,file_hash,file_size,status,stage,uploaded_by,created_at)
                values (?,'APPLICATION_INVENTORY','sample','sample','sample',1,'READY','ACTIVE','admin',now())
                """,version);
        jdbc.update("""
                insert into application_inventory(id,version_id,source_row_number,application_id,application_name)
                values (gen_random_uuid(),?,1,'app-id','Inventory Application')
                """,version);
        scopes.assignScope(viewer,new AssignScopeRequest(null,"Inventory Application"),"ADMIN");
        assertThat(scopes.getUserScopes(viewer)).hasSize(1);
        jdbc.update("update cmdb_import_batch set stage='READY' where id=?",version);
        assertThatThrownBy(()->scopes.assignScope(viewer,new AssignScopeRequest(null,"Inventory Application"),"ADMIN"))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void requestLengthsFollowDatabaseLimits() {
        assertThat(validator.validate(new CreateUserRequest("valid@transunion.com","a".repeat(255),"USER"))).isEmpty();
        assertThat(validator.validate(new CreateUserRequest("valid@transunion.com","a".repeat(256),"USER"))).hasSize(1);
        assertThat(validator.validate(new AssignScopeRequest("1".repeat(46),"a".repeat(1001)))).hasSize(2);
    }
}
