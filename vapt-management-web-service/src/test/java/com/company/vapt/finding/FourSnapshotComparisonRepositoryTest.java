package com.company.vapt.finding;

import com.company.vapt.finding.repository.FourSnapshotComparisonRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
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

}
