package com.company.vapt.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:h2_console_prod;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver","spring.flyway.locations=classpath:db/migration/h2",
        "spring.flyway.target=4","vapt.storage.root-dir=./target/test-storage",
        "vapt.security.admin-initial-password=ConsoleTestAdmin!42"})
@AutoConfigureMockMvc
@ActiveProfiles("prod")
class H2ConsoleProductionDisabledTest {
    @Autowired MockMvc mvc;
    @Autowired Environment environment;
    @Test @WithMockUser(username="admin",roles="ADMIN")
    void consoleIsDisabledOutsideDevelopment() throws Exception {
        assertEquals("false",environment.getProperty("spring.h2.console.enabled","false"));
        mvc.perform(get("/h2-console/")).andExpect(status().isForbidden());
    }
}
