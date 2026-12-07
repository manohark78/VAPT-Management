package com.company.vapt.enrichment;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.entity.CmdbRecordLookup;
import com.company.vapt.cmdb.repository.CmdbRecordLookupRepository;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.enrichment.service.CmdbLookupProjection;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CmdbLookupIndexCacheTest {
    @Test
    void cachesLookupProjectionFromTypedInventoryRows() {
        UUID version = UUID.randomUUID();
        UUID finding = UUID.randomUUID();
        CmdbRecord record = new CmdbRecord(finding, version, 17, "host-17", "{}");
        CmdbRecordRepository records = mock(CmdbRecordRepository.class);
        CmdbLookupProjection projection = mock(CmdbLookupProjection.class);
        when(records.datasetKey(version)).thenReturn("SERVER");
        when(records.findByVersionIdOrderBySourceRowNumber(version)).thenReturn(List.of(record));
        when(projection.fromRecord(record, "SERVER")).thenReturn(List.of(
                new CmdbRecordLookup(version, finding, 17, "Hostname", "hash-17", "host-17")));

        CmdbRecordLookupRepository index = new CmdbRecordLookupRepository(records, projection);
        index.indexVersion(version);
        index.indexVersion(version);

        assertThat(index.countByHashes(version, "Hostname", List.of("hash-17")))
                .containsExactly(new Object[]{"hash-17", 1L});
        assertThat(index.candidateSamples(version, "Hostname", List.of("hash-17"), 20))
                .hasSize(1);
        verify(records, times(1)).findByVersionIdOrderBySourceRowNumber(version);
    }
}
