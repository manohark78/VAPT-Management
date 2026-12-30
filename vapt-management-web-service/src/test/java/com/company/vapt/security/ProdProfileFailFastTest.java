package com.company.vapt.security;

import com.company.vapt.VaptApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.junit.jupiter.api.Assertions.assertThrows;

class ProdProfileFailFastTest {

    @Test
    void prodProfileFailsFastWhenPostgreSqlDatasourceIsNotConfigured() {
        assertThrows(Exception.class, () -> {
            try (var ctx = new SpringApplicationBuilder(VaptApplication.class)
                    .web(WebApplicationType.NONE)
                    .profiles("prod")
                    .properties(
                            "spring.main.banner-mode=off",
                            "vapt.storage.root-dir=./target/prod-failfast-storage",
                            "vapt.security.admin-initial-password=ProdFailFast!42"
                    )
                    .run()) {
                // Must fail before context becomes active without VAPT_DB_URL/USERNAME/PASSWORD
            }
        });
    }
}
