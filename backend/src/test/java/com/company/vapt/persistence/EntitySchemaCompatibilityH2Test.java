package com.company.vapt.persistence;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Runs the metadata audit on plain H2, without PostgreSQL compatibility mode. */
@SpringBootTest
@ActiveProfiles("h2-compatibility-test")
class EntitySchemaCompatibilityH2Test {
    @Autowired DataSource dataSource;
    @Autowired EntityManagerFactory entityManagerFactory;

    @Test
    void everyJpaEntityMatchesFlywaySchema() throws SQLException {
        EntitySchemaCompatibilityAssertions.assertEntityMappings(dataSource, entityManagerFactory);
        try (var connection = dataSource.getConnection()) {
            assertEquals("H2", connection.getMetaData().getDatabaseProductName());
        }
    }
}
