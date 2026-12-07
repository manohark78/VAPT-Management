package com.company.vapt.cmdb.repository;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.entity.CmdbRecordLookup;
import com.company.vapt.enrichment.service.CmdbLookupProjection;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bounded in-process search projection over immutable rows in the approved inventory tables. */
@Repository
public class CmdbRecordLookupRepository {
    private static final int CACHE_VERSIONS = 8;
    private final CmdbRecordRepository records;
    private final CmdbLookupProjection projection;
    private final Map<UUID, VersionIndex> versions = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<UUID, VersionIndex> eldest) {
            return size() > CACHE_VERSIONS;
        }
    };

    public CmdbRecordLookupRepository(CmdbRecordRepository records, CmdbLookupProjection projection) {
        this.records = records; this.projection = projection;
    }

    public synchronized void indexVersion(UUID versionId) {
        if (versions.containsKey(versionId)) return;
        Map<String, Map<String, List<CmdbRecordLookup>>> index = new LinkedHashMap<>();
        String dataset = records.datasetKey(versionId);
        for (CmdbRecord record : records.findByVersionIdOrderBySourceRowNumber(versionId)) {
            for (CmdbRecordLookup lookup : projection.fromRecord(record, dataset)) {
                index.computeIfAbsent(lookup.getFieldName(), ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(lookup.getValueHash(), ignored -> new ArrayList<>()).add(lookup);
            }
        }
        versions.put(versionId, new VersionIndex(index));
    }

    public List<Object[]> countByHashes(UUID versionId, String fieldName, Collection<String> hashes) {
        if (hashes == null || hashes.isEmpty()) return List.of();
        VersionIndex index = index(versionId);
        Map<String, List<CmdbRecordLookup>> fields = index.fields().getOrDefault(fieldName, Map.of());
        List<Object[]> results = new ArrayList<>();
        for (String hash : hashes) {
            List<CmdbRecordLookup> found = fields.get(hash);
            if (found != null) results.add(new Object[]{hash, (long) found.size()});
        }
        return results;
    }

    public List<Object[]> candidateSamples(UUID versionId, String fieldName, Collection<String> hashes, int candidateLimit) {
        if (hashes == null || hashes.isEmpty() || candidateLimit <= 0) return List.of();
        VersionIndex index = index(versionId);
        Map<String, List<CmdbRecordLookup>> fields = index.fields().getOrDefault(fieldName, Map.of());
        List<Object[]> results = new ArrayList<>();
        for (String hash : hashes) {
            List<CmdbRecordLookup> rows = fields.getOrDefault(hash, List.of());
            for (int i = 0; i < Math.min(candidateLimit, rows.size()); i++) {
                CmdbRecordLookup row = rows.get(i);
                results.add(new Object[]{row.getId(), row.getRecordId(), row.getValueHash(),
                        row.getSourceRowNumber(), row.getNormalizedValue()});
            }
        }
        return results;
    }

    public synchronized long countByVersionId(UUID versionId) {
        return index(versionId).fields().values().stream().flatMap(field -> field.values().stream()).mapToLong(List::size).sum();
    }

    public synchronized void evict(UUID versionId) { versions.remove(versionId); }

    private synchronized VersionIndex index(UUID versionId) {
        VersionIndex existing = versions.get(versionId);
        if (existing != null) return existing;
        indexVersion(versionId);
        return versions.get(versionId);
    }

    private record VersionIndex(Map<String, Map<String, List<CmdbRecordLookup>>> fields) { }
}
