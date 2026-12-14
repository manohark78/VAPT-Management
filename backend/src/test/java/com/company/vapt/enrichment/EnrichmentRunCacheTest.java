package com.company.vapt.enrichment;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.enrichment.service.CmdbLookupResolver;
import com.company.vapt.enrichment.service.EnrichmentRunCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link EnrichmentRunCache}.
 * <p>
 * Validates cache functionality including pre-loading, retrieval, statistics tracking,
 * and bulk record loading operations.
 * </p>
 */
@ExtendWith(MockitoExtension.class)
class EnrichmentRunCacheTest {
    
    @Mock
    private CmdbRecordRepository cmdbRecordRepository;
    
    @Mock
    private JdbcTemplate jdbcTemplate;
    
    @Mock
    private CmdbLookupResolver lookupResolver;
    
    private EnrichmentRunCache cache;
    
    @BeforeEach
    void setUp() {
        cache = new EnrichmentRunCache(cmdbRecordRepository, jdbcTemplate);
    }
    
    @Test
    void testPrimeServerLookups_withValidData_loadsSuccessfully() {
        // Arrange
        UUID versionId = UUID.randomUUID();
        List<CmdbRecord> mockRecords = createMockServerRecords(versionId);
        
        when(cmdbRecordRepository.findByVersionIdOrderBySourceRowNumber(versionId))
                .thenReturn(mockRecords);
        
        Map<String, CmdbLookupResolver.MatchSet> ipMatches = Map.of(
                "192.168.1.1", CmdbLookupResolver.MatchSet.matched(
                        new CmdbLookupResolver.Candidate(UUID.randomUUID(), 1))
        );
        
        when(lookupResolver.resolve(eq(versionId), eq("IP Address"), any()))
                .thenReturn(ipMatches);
        
        // Act
        cache.primeServerLookups(versionId, lookupResolver);
        
        // Assert
        verify(cmdbRecordRepository).findByVersionIdOrderBySourceRowNumber(versionId);
        verify(lookupResolver, atLeastOnce()).resolve(eq(versionId), anyString(), any());
        
        // Verify cached data is accessible
        CmdbLookupResolver.MatchSet cached = cache.getCached("SERVER", "IP Address", "192.168.1.1");
        assertNotNull(cached);
        assertEquals("MATCHED", cached.status());
    }
    
    @Test
    void testPrimeServerLookups_withNullVersionId_skipsGracefully() {
        // Act
        cache.primeServerLookups(null, lookupResolver);
        
        // Assert
        verify(cmdbRecordRepository, never()).findByVersionIdOrderBySourceRowNumber(any());
        assertEquals(0, cache.getCacheHits());
        assertEquals(0, cache.getCacheMisses());
    }
    
    @Test
    void testPrimeServerLookups_withEmptyRecords_logsWarning() {
        // Arrange
        UUID versionId = UUID.randomUUID();
        when(cmdbRecordRepository.findByVersionIdOrderBySourceRowNumber(versionId))
                .thenReturn(List.of());
        
        // Act
        cache.primeServerLookups(versionId, lookupResolver);
        
        // Assert
        verify(cmdbRecordRepository).findByVersionIdOrderBySourceRowNumber(versionId);
        verify(lookupResolver, never()).resolve(any(), any(), any());
    }
    
    @Test
    void testPrimeOwnerEmailMappings_withValidData_loadsSuccessfully() {
        // Arrange
        UUID versionId = UUID.randomUUID();
        List<CmdbRecord> mockRecords = createMockOwnerRecords(versionId);
        
        when(cmdbRecordRepository.findByVersionIdOrderBySourceRowNumber(versionId))
                .thenReturn(mockRecords);
        
        Map<String, CmdbLookupResolver.MatchSet> emailMatches = Map.of(
                "john.doe@company.com", CmdbLookupResolver.MatchSet.matched(
                        new CmdbLookupResolver.Candidate(UUID.randomUUID(), 1))
        );
        
        when(lookupResolver.resolve(eq(versionId), eq("Email"), any()))
                .thenReturn(emailMatches);
        
        // Act
        cache.primeOwnerEmailMappings(versionId, lookupResolver);
        
        // Assert
        verify(cmdbRecordRepository).findByVersionIdOrderBySourceRowNumber(versionId);
        verify(lookupResolver, atLeastOnce()).resolve(eq(versionId), anyString(), any());
    }
    
    @Test
    void testPrimeApplicationInventory_withValidData_loadsSuccessfully() {
        // Arrange
        UUID versionId = UUID.randomUUID();
        List<CmdbRecord> mockRecords = createMockApplicationRecords(versionId);
        
        when(cmdbRecordRepository.findByVersionIdOrderBySourceRowNumber(versionId))
                .thenReturn(mockRecords);
        
        Map<String, CmdbLookupResolver.MatchSet> appMatches = Map.of(
                "APP-12345", CmdbLookupResolver.MatchSet.matched(
                        new CmdbLookupResolver.Candidate(UUID.randomUUID(), 1))
        );
        
        when(lookupResolver.resolve(eq(versionId), eq("Application ID"), any()))
                .thenReturn(appMatches);
        
        // Act
        cache.primeApplicationInventory(versionId, lookupResolver);
        
        // Assert
        verify(cmdbRecordRepository).findByVersionIdOrderBySourceRowNumber(versionId);
        verify(lookupResolver, atLeastOnce()).resolve(eq(versionId), anyString(), any());
    }
    
    @Test
    void testGetCached_withCachedValue_returnsCachedMatchSet() {
        // Arrange
        UUID versionId = UUID.randomUUID();
        List<CmdbRecord> mockRecords = createMockServerRecords(versionId);
        
        when(cmdbRecordRepository.findByVersionIdOrderBySourceRowNumber(versionId))
                .thenReturn(mockRecords);
        
        UUID recordId = UUID.randomUUID();
        Map<String, CmdbLookupResolver.MatchSet> ipMatches = Map.of(
                "192.168.1.1", CmdbLookupResolver.MatchSet.matched(
                        new CmdbLookupResolver.Candidate(recordId, 1))
        );
        
        when(lookupResolver.resolve(eq(versionId), eq("IP Address"), any()))
                .thenReturn(ipMatches);
        
        cache.primeServerLookups(versionId, lookupResolver);
        
        // Act
        CmdbLookupResolver.MatchSet result = cache.getCached("SERVER", "IP Address", "192.168.1.1");
        
        // Assert
        assertNotNull(result);
        assertEquals("MATCHED", result.status());
        assertEquals(recordId, result.uniqueCandidate().recordId());
        assertEquals(1, cache.getCacheHits());
        assertEquals(0, cache.getCacheMisses());
    }
    
    @Test
    void testGetCached_withUncachedValue_returnsNull() {
        // Act
        CmdbLookupResolver.MatchSet result = cache.getCached("SERVER", "IP Address", "10.0.0.1");
        
        // Assert
        assertNull(result);
        assertEquals(0, cache.getCacheHits());
        assertEquals(1, cache.getCacheMisses());
    }
    
    @Test
    void testGetCached_tracksCacheStatistics() {
        // Arrange
        UUID versionId = UUID.randomUUID();
        List<CmdbRecord> mockRecords = createMockServerRecords(versionId);
        
        when(cmdbRecordRepository.findByVersionIdOrderBySourceRowNumber(versionId))
                .thenReturn(mockRecords);
        
        Map<String, CmdbLookupResolver.MatchSet> ipMatches = Map.of(
                "192.168.1.1", CmdbLookupResolver.MatchSet.matched(
                        new CmdbLookupResolver.Candidate(UUID.randomUUID(), 1))
        );
        
        when(lookupResolver.resolve(eq(versionId), eq("IP Address"), any()))
                .thenReturn(ipMatches);
        
        cache.primeServerLookups(versionId, lookupResolver);
        
        // Act - Perform multiple lookups
        cache.getCached("SERVER", "IP Address", "192.168.1.1"); // hit
        cache.getCached("SERVER", "IP Address", "192.168.1.1"); // hit
        cache.getCached("SERVER", "IP Address", "10.0.0.1");    // miss
        cache.getCached("SERVER", "Hostname", "unknown");        // miss (field not cached)
        
        // Assert
        assertEquals(2, cache.getCacheHits());
        assertEquals(2, cache.getCacheMisses());
        assertEquals(0.5, cache.getHitRate(), 0.01);
    }
    
    @Test
    void testGetBulkRecords_withValidIds_loadsBulkRecords() {
        // Arrange
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        Set<UUID> recordIds = Set.of(id1, id2);
        
        List<CmdbRecord> mockRecords = List.of(
                createMockRecord(id1, "record1.json"),
                createMockRecord(id2, "record2.json")
        );
        
        when(cmdbRecordRepository.findAllById(anyCollection()))
                .thenReturn(mockRecords);
        
        // Act
        Map<UUID, CmdbRecord> result = cache.getBulkRecords(recordIds);
        
        // Assert
        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.containsKey(id1));
        assertTrue(result.containsKey(id2));
        assertEquals(2, cache.getRecordsLoaded());
        
        verify(cmdbRecordRepository).findAllById(anyCollection());
    }
    
    @Test
    void testGetBulkRecords_withEmptySet_returnsEmptyMap() {
        // Act
        Map<UUID, CmdbRecord> result = cache.getBulkRecords(Set.of());
        
        // Assert
        assertNotNull(result);
        assertTrue(result.isEmpty());
        verify(cmdbRecordRepository, never()).findAllById(any());
    }
    
    @Test
    void testGetBulkRecords_withNullSet_returnsEmptyMap() {
        // Act
        Map<UUID, CmdbRecord> result = cache.getBulkRecords(null);
        
        // Assert
        assertNotNull(result);
        assertTrue(result.isEmpty());
        verify(cmdbRecordRepository, never()).findAllById(any());
    }
    
    @Test
    void testGetBulkRecords_cachesCachedRecords_avoidsRedundantFetch() {
        // Arrange
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        UUID id3 = UUID.randomUUID();
        
        // First load: id1 and id2
        when(cmdbRecordRepository.findAllById(argThat(ids -> {
            List<UUID> list = new java.util.ArrayList<>();
            ids.forEach(list::add);
            return list.size() == 2 && list.containsAll(List.of(id1, id2));
        }))).thenReturn(List.of(
                createMockRecord(id1, "record1.json"),
                createMockRecord(id2, "record2.json")
        ));
        
        cache.getBulkRecords(Set.of(id1, id2));
        
        // Second load: id2 (cached) and id3 (new)
        when(cmdbRecordRepository.findAllById(argThat(ids -> {
            List<UUID> list = new java.util.ArrayList<>();
            ids.forEach(list::add);
            return list.size() == 1 && list.contains(id3);
        }))).thenReturn(List.of(
                createMockRecord(id3, "record3.json")
        ));
        
        // Act
        Map<UUID, CmdbRecord> result = cache.getBulkRecords(Set.of(id2, id3));
        
        // Assert
        assertEquals(2, result.size());
        assertTrue(result.containsKey(id2)); // from cache
        assertTrue(result.containsKey(id3)); // newly loaded
        assertEquals(3, cache.getRecordsLoaded()); // total: 2 from first + 1 from second
        
        verify(cmdbRecordRepository, times(2)).findAllById(any());
    }
    
    @Test
    void testGetCachedRecord_withCachedRecord_returnsRecord() {
        // Arrange
        UUID recordId = UUID.randomUUID();
        CmdbRecord mockRecord = createMockRecord(recordId, "test.json");
        
        when(cmdbRecordRepository.findAllById(anyCollection()))
                .thenReturn(List.of(mockRecord));
        
        cache.getBulkRecords(Set.of(recordId));
        
        // Act
        CmdbRecord result = cache.getCachedRecord(recordId);
        
        // Assert
        assertNotNull(result);
        assertEquals(recordId, result.getId());
        assertEquals(1, cache.getCacheHits());
    }
    
    @Test
    void testGetCachedRecord_withUncachedRecord_returnsNull() {
        // Act
        CmdbRecord result = cache.getCachedRecord(UUID.randomUUID());
        
        // Assert
        assertNull(result);
        assertEquals(1, cache.getCacheMisses());
    }
    
    @Test
    void testGetCachedRecord_withNullId_returnsNull() {
        // Act
        CmdbRecord result = cache.getCachedRecord(null);
        
        // Assert
        assertNull(result);
        assertEquals(0, cache.getCacheMisses()); // null check happens before miss tracking
    }
    
    @Test
    void testPrimeRecords_preloadsRecords() {
        // Arrange
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        
        when(cmdbRecordRepository.findAllById(anyCollection()))
                .thenReturn(List.of(
                        createMockRecord(id1, "record1.json"),
                        createMockRecord(id2, "record2.json")
                ));
        
        // Act
        cache.primeRecords(List.of(id1, id2));
        
        // Assert
        CmdbRecord record1 = cache.getCachedRecord(id1);
        CmdbRecord record2 = cache.getCachedRecord(id2);
        
        assertNotNull(record1);
        assertNotNull(record2);
        assertEquals(2, cache.getRecordsLoaded());
        verify(cmdbRecordRepository).findAllById(anyCollection());
    }
    
    @Test
    void testGetHitRate_withNoLookups_returnsZero() {
        // Act & Assert
        assertEquals(0.0, cache.getHitRate(), 0.001);
    }
    
    @Test
    void testGetHitRate_withMixedLookups_calculatesCorrectly() {
        // Arrange
        UUID versionId = UUID.randomUUID();
        List<CmdbRecord> mockRecords = createMockServerRecords(versionId);
        
        when(cmdbRecordRepository.findByVersionIdOrderBySourceRowNumber(versionId))
                .thenReturn(mockRecords);
        
        Map<String, CmdbLookupResolver.MatchSet> ipMatches = Map.of(
                "192.168.1.1", CmdbLookupResolver.MatchSet.matched(
                        new CmdbLookupResolver.Candidate(UUID.randomUUID(), 1))
        );
        
        when(lookupResolver.resolve(eq(versionId), eq("IP Address"), any()))
                .thenReturn(ipMatches);
        
        cache.primeServerLookups(versionId, lookupResolver);
        
        // Act - 3 hits, 1 miss
        cache.getCached("SERVER", "IP Address", "192.168.1.1");
        cache.getCached("SERVER", "IP Address", "192.168.1.1");
        cache.getCached("SERVER", "IP Address", "192.168.1.1");
        cache.getCached("SERVER", "IP Address", "10.0.0.1");
        
        // Assert
        assertEquals(0.75, cache.getHitRate(), 0.01); // 3 hits / 4 total = 75%
    }
    
    @Test
    void testLogStatistics_doesNotThrowException() {
        // Arrange
        UUID versionId = UUID.randomUUID();
        List<CmdbRecord> mockRecords = createMockServerRecords(versionId);
        
        when(cmdbRecordRepository.findByVersionIdOrderBySourceRowNumber(versionId))
                .thenReturn(mockRecords);
        
        Map<String, CmdbLookupResolver.MatchSet> ipMatches = Map.of(
                "192.168.1.1", CmdbLookupResolver.MatchSet.matched(
                        new CmdbLookupResolver.Candidate(UUID.randomUUID(), 1))
        );
        
        when(lookupResolver.resolve(eq(versionId), eq("IP Address"), any()))
                .thenReturn(ipMatches);
        
        cache.primeServerLookups(versionId, lookupResolver);
        cache.getCached("SERVER", "IP Address", "192.168.1.1");
        
        // Act & Assert - should not throw
        assertDoesNotThrow(() -> cache.logStatistics());
    }
    
    // --- Helper Methods ---
    
    private List<CmdbRecord> createMockServerRecords(UUID versionId) {
        return List.of(
                createMockRecord(UUID.randomUUID(), versionId, 1, 
                        "{\"fields\":{\"IP Address\":\"192.168.1.1\",\"Hostname\":\"server01\"}}")
        );
    }
    
    private List<CmdbRecord> createMockOwnerRecords(UUID versionId) {
        return List.of(
                createMockRecord(UUID.randomUUID(), versionId, 1,
                        "{\"fields\":{\"Email\":\"john.doe@company.com\",\"Preferred Name\":\"John Doe\"}}")
        );
    }
    
    private List<CmdbRecord> createMockApplicationRecords(UUID versionId) {
        return List.of(
                createMockRecord(UUID.randomUUID(), versionId, 1,
                        "{\"fields\":{\"Application ID\":\"APP-12345\",\"Application Name\":\"MyApp\"}}")
        );
    }
    
    private CmdbRecord createMockRecord(UUID id, String valuesJson) {
        return new CmdbRecord(id, UUID.randomUUID(), 1, "test-key", valuesJson);
    }
    
    private CmdbRecord createMockRecord(UUID id, UUID versionId, int row, String valuesJson) {
        return new CmdbRecord(id, versionId, row, "test-key", valuesJson);
    }
}
