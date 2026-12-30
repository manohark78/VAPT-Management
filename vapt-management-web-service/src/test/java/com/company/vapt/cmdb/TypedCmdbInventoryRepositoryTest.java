package com.company.vapt.cmdb;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import com.company.vapt.config.EmbeddedPostgresConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({EmbeddedPostgresConfiguration.class, CmdbRecordRepository.class})
class TypedCmdbInventoryRepositoryTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired CmdbRecordRepository records;
    private UUID versionId;

    @BeforeEach
    void setUp() {
        versionId = UUID.randomUUID();
        jdbc.update("insert into cmdb_import_batch(id,dataset_key,file_name,stored_path,file_hash,file_size,status,uploaded_by,created_at) values(?,?,?,?,?,?,?,?,?)",
                versionId,"SERVER","inventory.xlsx","server/test.dat","a".repeat(64),17L,"READY","test",java.sql.Timestamp.from(Instant.now()));
    }

    @Test
    void storesServerRowsInAssetInventoryAndReadsRowsBackForMatching() {
        String payload = "{\"fields\":{\"Hostname\":\"web01\",\"IP Address\":\"10.1.0.1\",\"Name\":\"web01.example.test\",\"OwnedBy\":\"Alice\"},\"source\":{}}";
        UUID rowId = UUID.randomUUID();
        records.saveChunk(versionId, List.of(new CmdbRecord(rowId, versionId, 2, "web01", payload)));

        assertThat(jdbc.queryForObject("select count(*) from asset_inventory where version_id=? and asset_type='SERVER' and hostname='web01' and ip_address='10.1.0.1'", Integer.class, versionId)).isEqualTo(1);
        assertThat(records.countVersionRows(versionId)).isEqualTo(1);
        assertThat(records.countDistinctKeys(versionId)).isEqualTo(1);
        assertThat(records.findByVersionIdOrderBySourceRowNumber(versionId)).singleElement()
                .satisfies(row -> {
                    assertThat(row.getId()).isEqualTo(rowId);
                    assertThat(row.getSourceRowNumber()).isEqualTo(2);
                    assertThat(row.getValuesJson()).isEqualTo(payload);
                });
        assertThat(records.deleteVersionRows(versionId)).isEqualTo(1);
        assertThat(records.countVersionRows(versionId)).isZero();
    }
}
