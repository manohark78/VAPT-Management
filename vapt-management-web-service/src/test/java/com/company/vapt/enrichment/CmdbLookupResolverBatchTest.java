package com.company.vapt.enrichment;

import com.company.vapt.cmdb.repository.CmdbRecordLookupRepository;
import com.company.vapt.enrichment.service.CmdbLookupNormalizer;
import com.company.vapt.enrichment.service.CmdbLookupResolver;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CmdbLookupResolverBatchTest {
    @Test
    void resolvesDistinctReportTargetsWithBoundedBulkQueriesPerField() {
        CmdbRecordLookupRepository repository = mock(CmdbRecordLookupRepository.class);
        CmdbLookupNormalizer normalizer = mock(CmdbLookupNormalizer.class);
        when(normalizer.normalize(anyString(), anyString())).thenAnswer(call -> call.getArgument(1));
        when(normalizer.hash(anyString())).thenAnswer(call -> call.getArgument(0));
        when(repository.countByHashes(any(UUID.class), anyString(), anyCollection())).thenReturn(List.of());
        when(repository.candidateSamples(any(UUID.class), anyString(), anyCollection(), anyInt())).thenReturn(List.of());
        CmdbLookupResolver resolver = new CmdbLookupResolver(repository, normalizer);
        List<CmdbLookupResolver.TargetInput> inputs = IntStream.range(0, 500)
                .mapToObj(i -> new CmdbLookupResolver.TargetInput("asset-" + i, "HOSTNAME"))
                .toList();

        resolver.resolveTargets(UUID.randomUUID(), inputs);

        // One count query plus one candidate query per populated field, independent of 500 source rows.
        verify(repository, times(3)).countByHashes(any(UUID.class), anyString(), anyCollection());
        verify(repository, times(3)).candidateSamples(any(UUID.class), anyString(), anyCollection(), anyInt());
    }
}
