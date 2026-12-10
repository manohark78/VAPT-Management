package com.company.vapt.finding;

import com.company.vapt.finding.repository.FourSnapshotComparisonRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.h2.jdbcx.JdbcDataSource;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FourSnapshotComparisonRepositoryTest {
    @Test
    void closesSourceRowsCteBeforeDeclaringScopedPivot() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(0L);
        FourSnapshotComparisonRepository repository = new FourSnapshotComparisonRepository(jdbc);

        repository.countIdentities("wiz_va", List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()), true, null);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sql.capture(), any(SqlParameterSource.class), eq(Long.class));
        assertThat(sql.getValue()).contains("source_rows as (select", "), pivot_rows as (select finding_id, identity_key");
        assertThat(sql.getValue()).contains("p.batch_id in (:batchIds)");
    }

    @Test
    void resolvesFindingsFromEarlierSnapshotsUntilTheyAreReopened() {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(jdbc.queryForMap(anyString(), any(SqlParameterSource.class))).thenReturn(java.util.Map.of(
                "new_count", 0L, "carried_count", 0L, "returned_count", 0L,
                "resolved_count", 1L, "pending_review_count", 0L, "reopened_count", 0L));
        FourSnapshotComparisonRepository repository = new FourSnapshotComparisonRepository(jdbc);

        var result = repository.counts("wiz_va", List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()), true, null, true);

        assertThat(result.resolvedFindings()).isEqualTo(1);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForMap(sql.capture(), any(SqlParameterSource.class));
        assertThat(sql.getValue()).contains("import_wiz_va_batch where id=:s3")
                .contains("event_type='RESOLVED'").contains("event_type='REOPENED'")
                .doesNotContain("e.batch_id=:s3 and e.event_type='RESOLVED'");
    }

    @Test
    void derivesAllSixMetricsFromPerReportPresenceAndReconciliationEvents() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:four_snapshot_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("create table wiz_va_finding(id uuid primary key, ip_address varchar(255), application_name varchar(1000))");
        jdbc.execute("create table wiz_va_batch_presence(finding_id uuid, batch_id uuid, classification varchar(40))");
        jdbc.execute("create table wiz_va_reconciliation(id uuid, finding_id uuid, batch_id uuid, event_type varchar(40), occurred_at timestamp with time zone)");
        jdbc.execute("create table import_wiz_va_batch(id uuid primary key, created_at timestamp with time zone, completed_at timestamp with time zone)");
        jdbc.execute("create table user_scope(user_id bigint, ip_address varchar(255), application_name varchar(1000))");

        List<UUID> batches = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        for (int i = 0; i < batches.size(); i++) {
            var time = java.time.Instant.parse("2026-01-0" + (i + 1) + "T00:00:00Z");
            jdbc.update("insert into import_wiz_va_batch(id,created_at,completed_at) values (?,?,?)", batches.get(i), java.sql.Timestamp.from(time), java.sql.Timestamp.from(time));
        }

        UUID brandNew = UUID.randomUUID(); addFinding(jdbc, brandNew, batches, 3);
        UUID carried = UUID.randomUUID(); addFinding(jdbc, carried, batches, 0, 2, 3);
        UUID returned = UUID.randomUUID(); addFinding(jdbc, returned, batches, 0, 3);
        UUID reopened = UUID.randomUUID(); addFinding(jdbc, reopened, batches, 0, 1, 3);
        jdbc.update("update wiz_va_batch_presence set classification='REOPENED' where finding_id=? and batch_id=?", reopened, batches.get(3));
        UUID resolved = UUID.randomUUID(); addFinding(jdbc, resolved, batches, 0, 1);
        UUID pending = UUID.randomUUID(); addFinding(jdbc, pending, batches, 0, 1);
        UUID reopenedAfterResolution = UUID.randomUUID(); addFinding(jdbc, reopenedAfterResolution, batches, 0, 1);
        jdbc.update("insert into wiz_va_reconciliation values (?,?,?,?,?)", UUID.randomUUID(), resolved, batches.get(1), "RESOLVED", java.sql.Timestamp.from(java.time.Instant.parse("2026-01-02T12:00:00Z")));
        jdbc.update("insert into wiz_va_reconciliation values (?,?,?,?,?)", UUID.randomUUID(), reopenedAfterResolution, batches.get(1), "RESOLVED", java.sql.Timestamp.from(java.time.Instant.parse("2026-01-02T12:00:00Z")));
        jdbc.update("insert into wiz_va_reconciliation values (?,?,?,?,?)", UUID.randomUUID(), reopenedAfterResolution, batches.get(2), "REOPENED", java.sql.Timestamp.from(java.time.Instant.parse("2026-01-03T12:00:00Z")));

        var counts = new FourSnapshotComparisonRepository(new NamedParameterJdbcTemplate(dataSource))
                .counts("wiz_va", batches, true, null, true);

        assertThat(counts.newFindings()).isEqualTo(1);
        assertThat(counts.carriedFindings()).isEqualTo(3);
        assertThat(counts.returnedFindings()).isEqualTo(2);
        assertThat(counts.resolvedFindings()).isEqualTo(1);
        assertThat(counts.pendingReview()).isEqualTo(2);
        assertThat(counts.reopenedFindings()).isEqualTo(1);
    }

    private static void addFinding(JdbcTemplate jdbc, UUID id, List<UUID> batches, int... presentAt) {
        jdbc.update("insert into wiz_va_finding(id) values (?)", id);
        for (int index : presentAt) {
            jdbc.update("insert into wiz_va_batch_presence(finding_id,batch_id,classification) values (?,?,?)",
                    id, batches.get(index), index == 0 ? "BASELINE" : "CARRIED");
        }
    }
}
