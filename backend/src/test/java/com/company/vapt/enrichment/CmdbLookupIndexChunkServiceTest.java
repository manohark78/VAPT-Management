package com.company.vapt.enrichment;

import com.company.vapt.cmdb.entity.CmdbLookupIndexProgress;
import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.entity.CmdbVersion;
import com.company.vapt.cmdb.repository.CmdbLookupIndexProgressRepository;
import com.company.vapt.cmdb.repository.CmdbLookupIndexStateRepository;
import com.company.vapt.cmdb.repository.CmdbRecordLookupRepository;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.cmdb.repository.CmdbVersionRepository;
import com.company.vapt.enrichment.service.CmdbLookupIndexChunkService;
import com.company.vapt.enrichment.service.CmdbLookupProjection;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CmdbLookupIndexChunkServiceTest {
    @Test
    void commitsProgressAfterEachChunkAndFinalizesOnlyAfterCountParity() {
        UUID versionId = UUID.randomUUID();
        CmdbVersion version = new CmdbVersion(versionId, "JAS", "jas.csv", "test/jas.csv", "checksum", "test");
        version.complete(0, "Sheet1", 1, "{}", "{}", 1, 1);
        CmdbRecord row = new CmdbRecord(versionId, 17, "host-17", "{}");
        CmdbLookupIndexProgress checkpoint = new CmdbLookupIndexProgress(versionId);

        CmdbVersionRepository versions = mock(CmdbVersionRepository.class);
        CmdbRecordRepository records = mock(CmdbRecordRepository.class);
        CmdbRecordLookupRepository lookups = mock(CmdbRecordLookupRepository.class);
        CmdbLookupIndexStateRepository states = mock(CmdbLookupIndexStateRepository.class);
        CmdbLookupIndexProgressRepository progress = mock(CmdbLookupIndexProgressRepository.class);
        CmdbLookupProjection projection = mock(CmdbLookupProjection.class);
        EntityManager entityManager = mock(EntityManager.class);
        when(versions.lockById(versionId)).thenReturn(Optional.of(version));
        when(progress.lockByVersionId(versionId)).thenReturn(Optional.of(checkpoint));
        when(records.findByVersionIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                eq(versionId), anyInt(), any(PageRequest.class))).thenReturn(List.of(row), List.of());
        when(projection.fromRecord(row, "JAS")).thenReturn(List.of());

        CmdbLookupIndexChunkService service = new CmdbLookupIndexChunkService(versions, records, lookups,
                states, progress, projection, entityManager);

        assertThat(service.processNext(versionId, 1)).isFalse();
        assertThat(checkpoint.getLastSourceRowNumber()).isEqualTo(17);
        assertThat(checkpoint.getIndexedRecordCount()).isEqualTo(1);
        assertThat(service.processNext(versionId, 1)).isTrue();
        verify(states).save(argThat(state -> state.getIndexedRecordCount() == 1));
        verify(progress).delete(checkpoint);
    }
}
