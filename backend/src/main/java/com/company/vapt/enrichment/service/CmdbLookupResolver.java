package com.company.vapt.enrichment.service;

import com.company.vapt.cmdb.repository.CmdbRecordLookupRepository;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.nio.ByteBuffer;
import java.util.stream.Collectors;

/** Batch-resolves hash keys and returns at most twenty candidate references per value. */
@Service
public class CmdbLookupResolver {
    private static final int MAX_CANDIDATE_REFERENCES = 20;
    private final CmdbRecordLookupRepository repository;
    private final CmdbLookupNormalizer normalizer;

    public CmdbLookupResolver(CmdbRecordLookupRepository repository, CmdbLookupNormalizer normalizer) {
        this.repository = repository; this.normalizer = normalizer;
    }

    public Map<String, MatchSet> resolve(UUID versionId, String field, Collection<String> normalizedValues) {
        Set<String> values = normalizedValues.stream().filter(v -> v != null && !v.isBlank()).collect(Collectors.toSet());
        if (values.isEmpty()) return Map.of();
        Map<String, String> valueByHash = new HashMap<>();
        values.forEach(value -> valueByHash.put(normalizer.hash(value), value));
        List<Object[]> counts = repository.countByHashes(versionId, field, valueByHash.keySet());
        Map<String, Long> countByHash = new HashMap<>();
        for (Object[] count : counts) countByHash.put(Objects.toString(count[0]), ((Number) count[1]).longValue());
        List<Object[]> samples = repository.candidateSamples(
                versionId, field, valueByHash.keySet(), MAX_CANDIDATE_REFERENCES);
        Map<String, List<Candidate>> candidatesByHash = new HashMap<>();
        for (Object[] row : samples) {
            String hash = Objects.toString(row[2]);
            String requested = valueByHash.get(hash);
            String normalized = readText(row[4]);
            if (requested == null || !requested.equals(normalized)) continue;
            UUID recordId = asUuid(row[1]);
            candidatesByHash.computeIfAbsent(hash, ignored -> new ArrayList<>())
                    .add(new Candidate(recordId, ((Number) row[3]).intValue()));
        }
        Map<String, MatchSet> result = new HashMap<>();
        for (var entry : valueByHash.entrySet()) {
            long count = countByHash.getOrDefault(entry.getKey(), 0L);
            List<Candidate> candidates = candidatesByHash.getOrDefault(entry.getKey(), List.of());
            if (count == 0 || candidates.isEmpty()) result.put(entry.getValue(), MatchSet.unmatched());
            else if (count == 1 && candidates.size() == 1) result.put(entry.getValue(), MatchSet.matched(candidates.getFirst()));
            else result.put(entry.getValue(), MatchSet.ambiguous(count, candidates));
        }
        return result;
    }

    public MatchSet resolveTarget(UUID versionId, String target, String targetType) {
        return resolveTarget(versionId, target, targetType, null);
    }

    public MatchSet resolveTarget(UUID versionId, String target, String targetType, String[] matchMethodOut) {
        if (versionId == null || target == null || target.isBlank()) {
            return MatchSet.unmatched();
        }
        if ("IP".equals(targetType)) {
            Map<String, MatchSet> ipMap = resolve(versionId, "IP Address", List.of(target.trim()));
            MatchSet result = ipMap.getOrDefault(target.trim(), MatchSet.unmatched());
            if (matchMethodOut != null && !"UNMATCHED".equals(result.status()))
                matchMethodOut[0] = "EXACT_IP";
            return result;
        }
        String norm = HostnameMatcher.normalize(target);
        if (norm == null) return MatchSet.unmatched();

        // 1. Exact Host match
        Map<String, MatchSet> exactMap = resolve(versionId, "Host", List.of(norm));
        MatchSet exact = exactMap.getOrDefault(norm, MatchSet.unmatched());
        if (!"UNMATCHED".equals(exact.status())) {
            if (matchMethodOut != null) matchMethodOut[0] = "EXACT_HOST";
            return exact;
        }
        // 2. Exact FQDN match
        Map<String, MatchSet> fqdnMap = resolve(versionId, "FQDN", List.of(norm));
        MatchSet fqdn = fqdnMap.getOrDefault(norm, MatchSet.unmatched());
        if (!"UNMATCHED".equals(fqdn.status())) {
            if (matchMethodOut != null) matchMethodOut[0] = "EXACT_FQDN";
            return fqdn;
        }

        // 3. Short-to-FQDN or FQDN-to-short / middle-label match
        if (HostnameMatcher.isShortHostname(norm)) {
            Map<String, MatchSet> shortLabelMap = resolve(versionId, "HostShortLabel", List.of(norm));
            MatchSet shortResult = shortLabelMap.getOrDefault(norm, MatchSet.unmatched());
            if (!"UNMATCHED".equals(shortResult.status()) && matchMethodOut != null)
                matchMethodOut[0] = "CONFIGURED_FQDN_TO_HOST";
            return shortResult;
        } else if (HostnameMatcher.isFqdn(norm)) {
            // Try each label in the FQDN (first, middle segments) against Host
            String[] labels = norm.split("\\.", -1);
            for (String label : labels) {
                if (label.isBlank()) continue;
                Map<String, MatchSet> shortHostMap = resolve(versionId, "Host", List.of(label));
                MatchSet shortHost = shortHostMap.getOrDefault(label, MatchSet.unmatched());
                if (!"UNMATCHED".equals(shortHost.status())) {
                    if (matchMethodOut != null) matchMethodOut[0] = "CONFIGURED_FQDN_TO_HOST";
                    return shortHost;
                }
            }
        }
        return MatchSet.unmatched();
    }

    private String readText(Object value) {
        if (value == null) return null;
        if (value instanceof java.sql.Clob clob) {
            try {
                long length = clob.length();
                if (length > Integer.MAX_VALUE) return null;
                return clob.getSubString(1, (int) length);
            } catch (java.sql.SQLException e) { throw new IllegalStateException("Could not read a CMDB lookup value"); }
        }
        return value.toString();
    }

    private UUID asUuid(Object value) {
        if (value instanceof UUID id) return id;
        if (value instanceof byte[] bytes && bytes.length == 16) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            return new UUID(buffer.getLong(), buffer.getLong());
        }
        return UUID.fromString(Objects.toString(value));
    }

    public record Candidate(UUID recordId, int sourceRowNumber) { }
    public record MatchSet(String status, long candidateCount, Candidate uniqueCandidate, List<Candidate> candidates) {
        static MatchSet unmatched() { return new MatchSet("UNMATCHED", 0, null, List.of()); }
        static MatchSet matched(Candidate candidate) { return new MatchSet("MATCHED", 1, candidate, List.of(candidate)); }
        static MatchSet ambiguous(long count, List<Candidate> candidates) {
            return new MatchSet("AMBIGUOUS", count, null, List.copyOf(candidates));
        }
    }
}
