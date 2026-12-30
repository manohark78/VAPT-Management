package com.company.vapt.enrichment;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.entity.CmdbRecordLookup;
import com.company.vapt.cmdb.repository.CmdbRecordLookupRepository;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.enrichment.service.CmdbLookupProjection;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CmdbLookupIndexCacheTest {
    @Test
    void persistsTypedInventoryProjectionOncePerVersion() {
        UUID version = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        CmdbRecord record = new CmdbRecord(recordId, version, 17, "host-17", "{}");
        CmdbRecordRepository records = mock(CmdbRecordRepository.class);
        CmdbLookupProjection projection = mock(CmdbLookupProjection.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any())).thenReturn(0L, 1L);
        when(records.datasetKey(version)).thenReturn("SERVER");
        when(records.findByVersionIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                eq(version), eq(0), any())).thenReturn(List.of(record));
        when(records.findByVersionIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                eq(version), eq(17), any())).thenReturn(List.of());
        when(projection.fromRecord(record, "SERVER")).thenReturn(List.of(
                new CmdbRecordLookup(version, recordId, 17, "Hostname", "hash-17", "host-17")));

        CmdbRecordLookupRepository index = new CmdbRecordLookupRepository(records, projection, jdbc);
        index.indexVersion(version);
        index.indexVersion(version);

        verify(jdbc, times(1)).batchUpdate(anyString(), anyList());
        verify(records, times(2)).findByVersionIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                eq(version), anyInt(), any());
        verify(projection).fromRecord(record, "SERVER");
    }
}
