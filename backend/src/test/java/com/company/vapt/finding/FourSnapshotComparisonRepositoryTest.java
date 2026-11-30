package com.company.vapt.finding;

import com.company.vapt.finding.repository.FourSnapshotComparisonRepository;
import com.company.vapt.finding.repository.ObservationTableRegistry;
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
        FourSnapshotComparisonRepository repository = new FourSnapshotComparisonRepository(jdbc, new ObservationTableRegistry());

        repository.countIdentities("WIZ", List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()), true, null);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForObject(sql.capture(), any(SqlParameterSource.class), eq(Long.class));
        assertThat(sql.getValue()).contains("source_rows as (select", ") , pivot_rows as (select identity_key");
        assertThat(sql.getValue()).contains("o.import_batch_id in (:batchIds)");
    }
}
