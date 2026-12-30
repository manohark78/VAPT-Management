package com.company.vapt.ingestion.storage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SourceRetentionJobTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @TempDir Path root;

    @Test void expiresOnlyFinishedSourcesAndKeepsHistory() throws Exception {
        StorageProperties props = new StorageProperties();
        props.setRootDir(root.toString());
        Path oldReport = source(false,"COMMITTED",31);
        Path merged = source(false,"MERGED",31);
        Path oldCmdb = source(true,"READY",31);
        Path inspecting = source(true,"INSPECTING",31);
        Path partial = source(false,"PARTIAL",31);
        Path current = source(false,"COMMITTED",1);
        new SourceRetentionJob(jdbc, manager, props,0).clean();
        assertTrue(Files.exists(oldReport));
        var job = new SourceRetentionJob(jdbc, manager, props,30);
        job.clean();
        job.clean();
        for (Path removed : new Path[]{oldReport,merged,oldCmdb}) assertFalse(Files.exists(removed));
        for (Path kept : new Path[]{inspecting,partial,current}) assertTrue(Files.exists(kept));
        assertEquals(1, jdbc.queryForObject("""
            select count(*) from import_internal_va_batch where stored_path=? and status='COMMITTED'
                and source_purged_at is not null
            """,Integer.class,"internal_va/"+oldReport.getFileName()));
        assertThrows(IllegalArgumentException.class,
                ()->SourceRetentionJob.purge(root,false,"internal_va","internal_va/../"+current.getFileName()));
        assertThrows(IllegalArgumentException.class,
                ()->SourceRetentionJob.purge(root,false,"internal_va","gcp_va/"+current.getFileName()));
    }

    private Path source(boolean cmdb,String status,int age) throws Exception {
        String folder=cmdb?"SERVER":"internal_va";
        String relative=folder+"/"+UUID.randomUUID()+".dat";
        Path path=(cmdb?root.resolve("cmdb"):root).resolve(relative);
        Files.createDirectories(path.getParent());
        Files.writeString(path,"test");
        String table=cmdb?"cmdb_import_batch":"import_internal_va_batch";
        jdbc.update("insert into "+table+"(id,file_name,stored_path,file_hash,file_size,status,uploaded_by,created_at,completed_at,"
            +(cmdb?"dataset_key,effective_date":"report_date")+") values (?,'source.csv',?,'hash',4,?,'test',now(),?,"
            +(cmdb?"'SERVER',current_date":"current_date")+")",UUID.randomUUID(),relative,status,
            Timestamp.from(Instant.now().minus(age, ChronoUnit.DAYS)));
        return path;
    }
}
