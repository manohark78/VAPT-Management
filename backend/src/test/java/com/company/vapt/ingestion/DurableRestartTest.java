package com.company.vapt.ingestion;

import com.company.vapt.config.EmbeddedPostgresConfiguration;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.assertEquals;

@EnabledIfSystemProperty(named="vapt.validate.restart",matches="true")
class DurableRestartTest {
    @Test void committedDataSurvivesRestartAndUncommittedWorkIsAbsent(@TempDir Path dir) throws Exception {
        var config=new EmbeddedPostgresConfiguration();
        var env=new MockEnvironment().withProperty("vapt.embedded-postgres.durable","true");
        env.setActiveProfiles("dev");
        for(int pass=0;pass<2;pass++){
            String path=dir.resolve("cluster").toString();
            try(var server=(AutoCloseable)config.embeddedPostgres(path,0,env);
                var pool=config.dataSource(server)){
                var db=new JdbcTemplate(pool);
                for(String setting:java.util.List.of("fsync","synchronous_commit","full_page_writes"))
                    assertEquals("on",db.queryForObject("show "+setting,String.class));
                if(pass==0){
                    db.execute("create table recovery_check(id int primary key)");
                    db.update("insert into recovery_check values (1)");
                    try(var connection=pool.getConnection();var statement=connection.createStatement()){
                        connection.setAutoCommit(false);
                        statement.executeUpdate("insert into recovery_check values (2)");
                    }
                } else {
                    assertEquals(java.util.List.of(1),db.queryForList("select id from recovery_check",Integer.class));
                }
            }
        }
    }
}
