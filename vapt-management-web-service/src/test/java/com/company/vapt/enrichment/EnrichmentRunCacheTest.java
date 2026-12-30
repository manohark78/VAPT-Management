package com.company.vapt.enrichment;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.enrichment.service.CmdbLookupResolver;
import com.company.vapt.enrichment.service.EnrichmentRunCache;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class EnrichmentRunCacheTest {
    private final CmdbRecordRepository records = mock(CmdbRecordRepository.class);
    private final CmdbLookupResolver resolver = mock(CmdbLookupResolver.class);

    @Test
    void resolveCachesMatchesAndMissesAcrossChunks() {
        UUID version = UUID.randomUUID();
        EnrichmentRunCache cache = new EnrichmentRunCache(records);
        CmdbLookupResolver.MatchSet match = CmdbLookupResolver.MatchSet.matched(
                new CmdbLookupResolver.Candidate(UUID.randomUUID(), 1));
        when(resolver.resolve(version, "Hostname", Set.of("srv1", "srv2")))
                .thenReturn(Map.of("srv1", match));

        assertEquals(match, cache.resolve("SERVER", version, "Hostname", List.of("srv1", "srv2"), resolver).get("srv1"));
        assertEquals("UNMATCHED", cache.resolve("SERVER", version, "Hostname", List.of("srv1", "srv2"), resolver)
                .get("srv2").status());

        verify(resolver, times(1)).resolve(version, "Hostname", Set.of("srv1", "srv2"));
        assertEquals(2, cache.getCacheMisses());
        assertEquals(2, cache.getCacheHits());
        assertEquals(0.5, cache.getHitRate());
    }

    @Test
    void resolveTargetsCachesTheResolvedBatch() {
        UUID version = UUID.randomUUID();
        EnrichmentRunCache cache = new EnrichmentRunCache(records);
        var input = new CmdbLookupResolver.TargetInput("srv1", "HOSTNAME");
        var result = new CmdbLookupResolver.TargetMatch(CmdbLookupResolver.MatchSet.unmatched(), null);
        when(resolver.resolveTargets(version, Set.of(input))).thenReturn(Map.of(input, result));

        assertEquals(result, cache.resolveTargets("SERVER", version, List.of(input), resolver).get(input));
        assertEquals(result, cache.resolveTargets("SERVER", version, List.of(input), resolver).get(input));

        verify(resolver, times(1)).resolveTargets(version, Set.of(input));
        assertEquals(1, cache.getCacheMisses());
        assertEquals(1, cache.getCacheHits());
    }

    @Test
    void bulkRecordReadLoadsEachRequestedRecordOnce() {
        UUID version = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        CmdbRecord record = new CmdbRecord(id, version, 4, "srv1", "{}");
        when(records.findAllById(any())).thenReturn(List.of(record));
        EnrichmentRunCache cache = new EnrichmentRunCache(records);

        assertEquals(record, cache.getBulkRecords(Set.of(id)).get(id));
        assertEquals(record, cache.getBulkRecords(Set.of(id)).get(id));
        verify(records, times(1)).findAllById(Set.of(id));
        assertEquals(1, cache.getRecordsLoaded());
    }

    @Test
    void emptyRequestsDoNotQueryRepositoriesOrResolvers() {
        EnrichmentRunCache cache = new EnrichmentRunCache(records);
        assertTrue(cache.getBulkRecords(Set.of()).isEmpty());
        assertTrue(cache.resolve("SERVER", UUID.randomUUID(), "Hostname", List.of(), resolver).isEmpty());
        verifyNoInteractions(records, resolver);
    }
}
