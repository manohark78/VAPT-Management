package com.company.vapt.enrichment.service;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Run-scoped memo for CMDB lookup results reused across enrichment chunks.
 * <p>
 * The resolver performs indexed, batched lookups for values not yet seen by this run. Results,
 * including unmatched results, are retained so later chunks can reuse them without repeating the
 * same resolver query. Candidate CMDB records are loaded by ID in batches and retained by this cache.
 * It deliberately does not copy the full CMDB inventory into memory at run start.
 * </p>
 * <p>
 * <strong>Thread Safety:</strong> This class uses {@link ConcurrentHashMap} for thread-safe concurrent
 * access within a single enrichment run. It is designed to be created once per enrichment run and shared
 * across chunk processing operations.
 * </p>
 * <p>
 * <strong>Performance Impact:</strong> Reduces repeated lookup and record-loading work by:
 * <ul>
 *   <li>Reusing versioned target and field lookup results across chunks</li>
 *   <li>Batch loading CMDB records instead of issuing per-record queries</li>
 *   <li>Caching matched and unmatched results for the lifetime of the run</li>
 * </ul>
 * </p>
 * <p>
 * <strong>Usage:</strong>
 * <pre>
 * EnrichmentRunCache cache = new EnrichmentRunCache(cmdbRecordRepository);
 * Map&lt;TargetInput, TargetMatch&gt; matches = cache.resolveTargets("SERVER", serverVersionId, inputs, resolver);
 * Map&lt;String, MatchSet&gt; owners = cache.resolve("OWNER_EMAIL_MAPPING", ownerVersionId,
 *         "Preferred Name", ownerNames, resolver);
 * Map&lt;UUID, CmdbRecord&gt; records = cache.getBulkRecords(recordIds);
 * </pre>
 * </p>
 * 
 * @see CmdbLookupResolver
 * @see com.company.vapt.enrichment.service.ReportToCmdbEnrichmentService
 */
public class EnrichmentRunCache {
    private static final Logger log = LoggerFactory.getLogger(EnrichmentRunCache.class);
    
    /**
     * Cache structure: dataset:field -> normalizedValue -> MatchSet
     * Example key: "SERVER:IP Address" maps to {"192.168.1.1" -> MatchSet}
     */
    private final Map<String, Map<String, CmdbLookupResolver.MatchSet>> cmdbLookups = new ConcurrentHashMap<>();
    
    /**
     * Cache of CMDB records by their UUID for fast bulk retrieval
     */
    private final Map<UUID, CmdbRecord> cmdbRecordsById = new ConcurrentHashMap<>();
    private final Map<String, CmdbLookupResolver.TargetMatch> targetMatches = new ConcurrentHashMap<>();
    
    // Statistics tracking
    private final AtomicLong cacheHits = new AtomicLong(0);
    private final AtomicLong cacheMisses = new AtomicLong(0);
    private final AtomicLong recordsLoaded = new AtomicLong(0);
    
    private final CmdbRecordRepository cmdbRecordRepository;
    private final JdbcTemplate jdbcTemplate;
    
    /**
     * Creates a new enrichment run cache.
     * 
     * @param cmdbRecordRepository repository for bulk loading CMDB records
     * @param jdbcTemplate JDBC access for the optional cache preload utilities
     */
    public EnrichmentRunCache(CmdbRecordRepository cmdbRecordRepository, JdbcTemplate jdbcTemplate) {
        this.cmdbRecordRepository = cmdbRecordRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Creates a run cache for lookup reuse and record loading without full-index priming. */
    public EnrichmentRunCache(CmdbRecordRepository cmdbRecordRepository) {
        this(cmdbRecordRepository, null);
    }

    /**
     * Resolves target inputs in batches while retaining the results for the lifetime of this run.
     * Repeated targets in later report chunks are served from memory, including unmatched targets.
     *
     * @param dataset logical pinned CMDB dataset name
     * @param versionId pinned CMDB version
     * @param inputs distinct targets needed by the current chunk
     * @param resolver batch lookup resolver
     * @return a target match for every supplied input
     */
    public Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> resolveTargets(
            String dataset, UUID versionId, Collection<CmdbLookupResolver.TargetInput> inputs,
            CmdbLookupResolver resolver) {
        if (versionId == null || inputs == null || inputs.isEmpty()) return Map.of();
        Map<CmdbLookupResolver.TargetInput, String> keys = new java.util.LinkedHashMap<>();
        Set<CmdbLookupResolver.TargetInput> uncached = new java.util.LinkedHashSet<>();
        for (CmdbLookupResolver.TargetInput input : inputs) {
            String key = targetKey(dataset, versionId, input);
            keys.put(input, key);
            if (!targetMatches.containsKey(key)) uncached.add(input);
        }
        if (!uncached.isEmpty()) {
            Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> loaded =
                    resolver.resolveTargets(versionId, uncached);
            for (CmdbLookupResolver.TargetInput input : uncached) {
                CmdbLookupResolver.TargetMatch match = loaded.getOrDefault(input,
                        new CmdbLookupResolver.TargetMatch(CmdbLookupResolver.MatchSet.unmatched(), null));
                targetMatches.put(keys.get(input), match);
            }
        }
        Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> result = new java.util.LinkedHashMap<>();
        for (var entry : keys.entrySet()) {
            CmdbLookupResolver.TargetMatch match = targetMatches.get(entry.getValue());
            if (uncached.contains(entry.getKey())) cacheMisses.incrementAndGet(); else cacheHits.incrementAndGet();
            result.put(entry.getKey(), match);
        }
        return result;
    }

    /** Resolves normalized values in a batch and caches both matches and misses for this run. */
    public Map<String, CmdbLookupResolver.MatchSet> resolve(
            String dataset, UUID versionId, String field, Collection<String> values,
            CmdbLookupResolver resolver) {
        if (versionId == null || values == null || values.isEmpty()) return Map.of();
        String cacheKey = versionedFieldKey(dataset, versionId, field);
        Map<String, CmdbLookupResolver.MatchSet> fieldCache = cmdbLookups.computeIfAbsent(
                cacheKey, ignored -> new ConcurrentHashMap<>());
        Set<String> requested = values.stream().filter(v -> v != null && !v.isBlank())
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        Set<String> uncached = requested.stream().filter(v -> !fieldCache.containsKey(v))
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        if (!uncached.isEmpty()) {
            Map<String, CmdbLookupResolver.MatchSet> loaded = resolver.resolve(versionId, field, uncached);
            for (String value : uncached) {
                fieldCache.put(value, loaded.getOrDefault(value, CmdbLookupResolver.MatchSet.unmatched()));
            }
        }
        Map<String, CmdbLookupResolver.MatchSet> result = new java.util.LinkedHashMap<>();
        for (String value : requested) {
            if (uncached.contains(value)) cacheMisses.incrementAndGet(); else cacheHits.incrementAndGet();
            result.put(value, fieldCache.get(value));
        }
        return result;
    }

    private String targetKey(String dataset, UUID versionId, CmdbLookupResolver.TargetInput input) {
        return dataset + ":" + versionId + ":" + Objects.toString(input.targetType(), "") + ":"
                + Objects.toString(input.target(), "");
    }

    private String versionedFieldKey(String dataset, UUID versionId, String field) {
        return dataset + ":" + versionId + ":" + field;
    }
    
    /**
     * Pre-loads all server-related CMDB lookups (SERVER, NETWORK, GCP datasets) for the given version.
     * <p>
     * This method loads lookup indexes for IP addresses, hostnames, FQDNs, and hostname short labels
     * to enable fast in-memory matching during enrichment.
     * </p>
     * <p>
     * Performance target: < 5 seconds for 100k CMDB records
     * </p>
     * 
     * @param versionId the CMDB version ID to load lookups from
     * @param resolver the lookup resolver to use for building indexes
     */
    public void primeServerLookups(UUID versionId, CmdbLookupResolver resolver) {
        if (versionId == null) {
            log.debug("operation=cache.prime dataset=SERVER status=SKIPPED reason=NULL_VERSION");
            return;
        }
        
        long startNanos = System.nanoTime();
        log.info("operation=cache.prime event=STARTED dataset=SERVER versionId={}", versionId);
        
        try {
            // Get all distinct normalized values for each field from cmdb_normalized_lookup table
            Set<String> ipAddresses = getDistinctNormalizedValues(versionId, "IP Address");
            Set<String> hostnames = getDistinctNormalizedValues(versionId, "Hostname");
            Set<String> fqdns = getDistinctNormalizedValues(versionId, "FQDN");
            Set<String> shortLabels = getDistinctNormalizedValues(versionId, "HostShortLabel");
            
            int totalValues = ipAddresses.size() + hostnames.size() + fqdns.size() + shortLabels.size();
            
            if (totalValues == 0) {
                log.warn("operation=cache.prime dataset=SERVER status=NO_DATA versionId={}", versionId);
                return;
            }
            
            // Batch resolve all lookup values
            int totalLookups = 0;
            
            if (!ipAddresses.isEmpty()) {
                Map<String, CmdbLookupResolver.MatchSet> ipMatches = resolver.resolve(versionId, "IP Address", ipAddresses);
                storeLookups("SERVER", "IP Address", ipMatches);
                totalLookups += ipMatches.size();
                log.debug("operation=cache.prime field=IP_Address loaded={}", ipMatches.size());
            }
            
            if (!hostnames.isEmpty()) {
                Map<String, CmdbLookupResolver.MatchSet> hostnameMatches = resolver.resolve(versionId, "Hostname", hostnames);
                storeLookups("SERVER", "Hostname", hostnameMatches);
                totalLookups += hostnameMatches.size();
                log.debug("operation=cache.prime field=Hostname loaded={}", hostnameMatches.size());
            }
            
            if (!fqdns.isEmpty()) {
                Map<String, CmdbLookupResolver.MatchSet> fqdnMatches = resolver.resolve(versionId, "FQDN", fqdns);
                storeLookups("SERVER", "FQDN", fqdnMatches);
                totalLookups += fqdnMatches.size();
                log.debug("operation=cache.prime field=FQDN loaded={}", fqdnMatches.size());
            }
            
            if (!shortLabels.isEmpty()) {
                Map<String, CmdbLookupResolver.MatchSet> labelMatches = resolver.resolve(versionId, "HostShortLabel", shortLabels);
                storeLookups("SERVER", "HostShortLabel", labelMatches);
                totalLookups += labelMatches.size();
                log.debug("operation=cache.prime field=HostShortLabel loaded={}", labelMatches.size());
            }
            
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            recordsLoaded.addAndGet(totalLookups);
            
            log.info("operation=cache.prime event=COMPLETED dataset=SERVER versionId={} lookups={} durationMs={}",
                    versionId, totalLookups, durationMs);
            
        } catch (Exception e) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.error("operation=cache.prime event=FAILED dataset=SERVER versionId={} durationMs={} error={}",
                    versionId, durationMs, e.getMessage(), e);
            throw new RuntimeException("Failed to prime server lookups for version " + versionId, e);
        }
    }
    
    /**
     * Pre-loads all owner email mapping lookups for the given version.
     * <p>
     * This method loads lookup indexes for email addresses and preferred names to support
     * owner name resolution during enrichment.
     * </p>
     * <p>
     * Performance target: < 2 seconds for 50k owner records
     * </p>
     * 
     * @param versionId the CMDB version ID to load lookups from
     * @param resolver the lookup resolver to use for building indexes
     */
    public void primeOwnerEmailMappings(UUID versionId, CmdbLookupResolver resolver) {
        if (versionId == null) {
            log.debug("operation=cache.prime dataset=OWNER_EMAIL_MAPPING status=SKIPPED reason=NULL_VERSION");
            return;
        }
        
        long startNanos = System.nanoTime();
        log.info("operation=cache.prime event=STARTED dataset=OWNER_EMAIL_MAPPING versionId={}", versionId);
        
        try {
            // Get all distinct normalized values for each field from cmdb_normalized_lookup table
            Set<String> emails = getDistinctNormalizedValues(versionId, "Email");
            Set<String> preferredNames = getDistinctNormalizedValues(versionId, "Preferred Name");
            
            int totalValues = emails.size() + preferredNames.size();
            
            if (totalValues == 0) {
                log.warn("operation=cache.prime dataset=OWNER_EMAIL_MAPPING status=NO_DATA versionId={}", versionId);
                return;
            }
            
            // Batch resolve all lookup values
            int totalLookups = 0;
            
            if (!emails.isEmpty()) {
                Map<String, CmdbLookupResolver.MatchSet> emailMatches = resolver.resolve(versionId, "Email", emails);
                storeLookups("OWNER_EMAIL_MAPPING", "Email", emailMatches);
                totalLookups += emailMatches.size();
                log.debug("operation=cache.prime field=Email loaded={}", emailMatches.size());
            }
            
            if (!preferredNames.isEmpty()) {
                Map<String, CmdbLookupResolver.MatchSet> nameMatches = resolver.resolve(versionId, "Preferred Name", preferredNames);
                storeLookups("OWNER_EMAIL_MAPPING", "Preferred Name", nameMatches);
                totalLookups += nameMatches.size();
                log.debug("operation=cache.prime field=PreferredName loaded={}", nameMatches.size());
            }
            
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            recordsLoaded.addAndGet(totalLookups);
            
            log.info("operation=cache.prime event=COMPLETED dataset=OWNER_EMAIL_MAPPING versionId={} lookups={} durationMs={}",
                    versionId, totalLookups, durationMs);
            
        } catch (Exception e) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.error("operation=cache.prime event=FAILED dataset=OWNER_EMAIL_MAPPING versionId={} durationMs={} error={}",
                    versionId, durationMs, e.getMessage(), e);
            throw new RuntimeException("Failed to prime owner email mappings for version " + versionId, e);
        }
    }
    
    /**
     * Pre-loads all application inventory lookups for the given version.
     * <p>
     * This method loads lookup indexes for application IDs and application names to support
     * application resolution during enrichment.
     * </p>
     * <p>
     * Performance target: < 1 second for 10k application records
     * </p>
     * 
     * @param versionId the CMDB version ID to load lookups from
     * @param resolver the lookup resolver to use for building indexes
     */
    public void primeApplicationInventory(UUID versionId, CmdbLookupResolver resolver) {
        if (versionId == null) {
            log.debug("operation=cache.prime dataset=APPLICATION_INVENTORY status=SKIPPED reason=NULL_VERSION");
            return;
        }
        
        long startNanos = System.nanoTime();
        log.info("operation=cache.prime event=STARTED dataset=APPLICATION_INVENTORY versionId={}", versionId);
        
        try {
            // Get all distinct normalized values for each field from cmdb_normalized_lookup table
            Set<String> applicationIds = getDistinctNormalizedValues(versionId, "Application ID");
            Set<String> applicationNames = getDistinctNormalizedValues(versionId, "Application Name");
            
            int totalValues = applicationIds.size() + applicationNames.size();
            
            if (totalValues == 0) {
                log.warn("operation=cache.prime dataset=APPLICATION_INVENTORY status=NO_DATA versionId={}", versionId);
                return;
            }
            
            // Batch resolve all lookup values
            int totalLookups = 0;
            
            if (!applicationIds.isEmpty()) {
                Map<String, CmdbLookupResolver.MatchSet> idMatches = resolver.resolve(versionId, "Application ID", applicationIds);
                storeLookups("APPLICATION_INVENTORY", "Application ID", idMatches);
                totalLookups += idMatches.size();
                log.debug("operation=cache.prime field=ApplicationID loaded={}", idMatches.size());
            }
            
            if (!applicationNames.isEmpty()) {
                Map<String, CmdbLookupResolver.MatchSet> nameMatches = resolver.resolve(versionId, "Application Name", applicationNames);
                storeLookups("APPLICATION_INVENTORY", "Application Name", nameMatches);
                totalLookups += nameMatches.size();
                log.debug("operation=cache.prime field=ApplicationName loaded={}", nameMatches.size());
            }
            
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            recordsLoaded.addAndGet(totalLookups);
            
            log.info("operation=cache.prime event=COMPLETED dataset=APPLICATION_INVENTORY versionId={} lookups={} durationMs={}",
                    versionId, totalLookups, durationMs);
            
        } catch (Exception e) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            log.error("operation=cache.prime event=FAILED dataset=APPLICATION_INVENTORY versionId={} durationMs={} error={}",
                    versionId, durationMs, e.getMessage(), e);
            throw new RuntimeException("Failed to prime application inventory for version " + versionId, e);
        }
    }
    
    /**
     * Retrieves a cached CMDB lookup result.
     * <p>
     * This method performs O(1) in-memory lookup and tracks cache hit/miss statistics.
     * </p>
     * 
     * @param dataset the CMDB dataset name (e.g., "SERVER", "OWNER_EMAIL_MAPPING")
     * @param field the field name being looked up (e.g., "IP Address", "Email")
     * @param normalizedValue the normalized value to look up
     * @return the cached MatchSet, or null if not found in cache
     */
    public CmdbLookupResolver.MatchSet getCached(String dataset, String field, String normalizedValue) {
        String cacheKey = dataset + ":" + field;
        Map<String, CmdbLookupResolver.MatchSet> fieldCache = cmdbLookups.get(cacheKey);
        
        if (fieldCache == null) {
            cacheMisses.incrementAndGet();
            return null;
        }
        
        CmdbLookupResolver.MatchSet result = fieldCache.get(normalizedValue);
        if (result != null) {
            cacheHits.incrementAndGet();
        } else {
            cacheMisses.incrementAndGet();
        }
        
        return result;
    }
    
    /**
     * Retrieves a cached CMDB record by its UUID.
     * <p>
     * Records must be pre-loaded using {@link #primeRecords(Collection)} before they can be retrieved.
     * </p>
     * 
     * @param recordId the UUID of the CMDB record
     * @return the cached CmdbRecord, or null if not found
     */
    public CmdbRecord getCachedRecord(UUID recordId) {
        if (recordId == null) {
            return null;
        }
        
        CmdbRecord record = cmdbRecordsById.get(recordId);
        if (record != null) {
            cacheHits.incrementAndGet();
        } else {
            cacheMisses.incrementAndGet();
        }
        
        return record;
    }
    
    /**
     * Bulk-loads CMDB records into the cache by their UUIDs.
     * <p>
     * This method performs a single database query to fetch multiple records and stores them
     * in the cache for fast subsequent retrieval. It automatically tracks loaded record counts.
     * </p>
     * 
     * @param recordIds the set of record UUIDs to load
     * @return a map of recordId -> CmdbRecord for all successfully loaded records
     */
    public Map<UUID, CmdbRecord> getBulkRecords(Set<UUID> recordIds) {
        if (recordIds == null || recordIds.isEmpty()) {
            return Map.of();
        }
        
        // Filter out already cached records
        Set<UUID> uncachedIds = recordIds.stream()
                .filter(id -> !cmdbRecordsById.containsKey(id))
                .collect(Collectors.toSet());
        
        if (!uncachedIds.isEmpty()) {
            long startNanos = System.nanoTime();
            List<CmdbRecord> loaded = cmdbRecordRepository.findAllById(uncachedIds);
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            
            // Add to cache
            for (CmdbRecord record : loaded) {
                cmdbRecordsById.put(record.getId(), record);
            }
            
            recordsLoaded.addAndGet(loaded.size());
            log.debug("operation=cache.bulkLoad requested={} loaded={} durationMs={}", 
                    uncachedIds.size(), loaded.size(), durationMs);
        }
        
        // Return all requested records (from cache)
        return recordIds.stream()
                .filter(cmdbRecordsById::containsKey)
                .collect(Collectors.toMap(id -> id, cmdbRecordsById::get));
    }
    
    /**
     * Pre-loads a collection of CMDB records into the cache.
     * <p>
     * This is useful for pre-loading known record IDs at the start of chunk processing.
     * </p>
     * 
     * @param recordIds the collection of record UUIDs to pre-load
     */
    public void primeRecords(Collection<UUID> recordIds) {
        if (recordIds == null || recordIds.isEmpty()) {
            return;
        }
        
        getBulkRecords(new java.util.HashSet<>(recordIds));
    }
    
    /**
     * Returns cache hit statistics.
     * 
     * @return the number of successful cache lookups
     */
    public long getCacheHits() {
        return cacheHits.get();
    }
    
    /**
     * Returns cache miss statistics.
     * 
     * @return the number of failed cache lookups (not found in cache)
     */
    public long getCacheMisses() {
        return cacheMisses.get();
    }
    
    /**
     * Returns the total number of CMDB records loaded into the cache.
     * 
     * @return the count of records loaded via bulk operations
     */
    public long getRecordsLoaded() {
        return recordsLoaded.get();
    }
    
    /**
     * Returns the cache hit rate as a percentage.
     * 
     * @return hit rate between 0.0 and 1.0, or 0.0 if no lookups have been performed
     */
    public double getHitRate() {
        long total = cacheHits.get() + cacheMisses.get();
        if (total == 0) {
            return 0.0;
        }
        return (double) cacheHits.get() / total;
    }
    
    /**
     * Logs cache statistics at INFO level.
     * <p>
     * Typically called at the end of an enrichment run to report cache effectiveness.
     * </p>
     */
    public void logStatistics() {
        long hits = cacheHits.get();
        long misses = cacheMisses.get();
        long total = hits + misses;
        double hitRate = getHitRate();
        
        log.info("operation=cache.statistics cacheHits={} cacheMisses={} totalLookups={} hitRate={} recordsLoaded={}",
                hits, misses, total, String.format("%.2f%%", hitRate * 100), recordsLoaded.get());
    }
    
    // --- Private Helper Methods ---
    
    /**
     * Retrieves all distinct normalized values for a specific field from the cmdb_normalized_lookup table.
     * <p>
     * This method queries the indexed lookup table to get all unique normalized values
     * that have been pre-computed for the given version and field.
     * </p>
     * 
     * @param versionId the CMDB version ID
     * @param fieldName the field name (e.g., "IP Address", "Hostname", "Email")
     * @return a set of all distinct normalized values for this field
     */
    private Set<String> getDistinctNormalizedValues(UUID versionId, String fieldName) {
        if (jdbcTemplate == null) throw new IllegalStateException("JDBC is required to prime CMDB lookup indexes");
        String sql = "SELECT DISTINCT normalized_value FROM cmdb_normalized_lookup " +
                     "WHERE version_id = ? AND field_name = ? AND normalized_value IS NOT NULL";
        
        List<String> values = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getString("normalized_value"),
                versionId,
                fieldName
        );
        
        return new HashSet<>(values);
    }
    
    /**
     * Stores a batch of lookup results in the cache.
     */
    private void storeLookups(String dataset, String field, Map<String, CmdbLookupResolver.MatchSet> lookups) {
        String cacheKey = dataset + ":" + field;
        cmdbLookups.computeIfAbsent(cacheKey, k -> new ConcurrentHashMap<>()).putAll(lookups);
    }
}
