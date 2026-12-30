package com.company.vapt.enrichment.cache;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.enrichment.service.CmdbLookupNormalizer;
import com.company.vapt.enrichment.service.CmdbLookupResolver;
import com.company.vapt.enrichment.service.HostnameMatcher;
import com.company.vapt.enrichment.service.HostnameNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.sql.Clob;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Universal, run-scoped in-memory CMDB cache for all 6 report types.
 * Loads all pinned CMDB lookup indexes and records once per enrichment run,
 * eliminating database lookups during parallel chunk processing.
 */
@Component
public class UniversalCmdbCache {

    private static final Logger log = LoggerFactory.getLogger(UniversalCmdbCache.class);
    private static final int MAX_CANDIDATE_REFERENCES = 20;

    private final JdbcTemplate jdbc;
    private final CmdbRecordRepository cmdbRecords;
    private final CmdbLookupNormalizer normalizer;
    private final HostnameNormalizer hostnameNormalizer;

    public UniversalCmdbCache(JdbcTemplate jdbc, CmdbRecordRepository cmdbRecords, CmdbLookupNormalizer normalizer,
                              HostnameNormalizer hostnameNormalizer) {
        this.jdbc = jdbc;
        this.cmdbRecords = cmdbRecords;
        this.normalizer = normalizer;
        this.hostnameNormalizer = hostnameNormalizer;
    }

    /**
     * Primes an immutable, thread-safe CMDB cache snapshot for all non-null CMDB versions
     * pinned on the given enrichment run.
     */
    public PrimedCache prime(EnrichmentRun run) {
        long started = System.nanoTime();
        Set<UUID> versionIds = requiredVersions(run);

        Map<UUID, Map<String, Map<String, CmdbLookupResolver.MatchSet>>> lookupsByVersion = new HashMap<>();
        Map<UUID, CmdbRecord> recordsById = new HashMap<>();

        for (UUID versionId : versionIds) {
            long vStart = System.nanoTime();
            Map<String, Map<String, List<CmdbLookupResolver.Candidate>>> rawCandidates = new HashMap<>();
            Map<String, Map<String, Long>> counts = new HashMap<>();

            jdbc.query(
                    "SELECT field_name, normalized_value, record_id, source_row_number "
                            + "FROM cmdb_normalized_lookup WHERE version_id = ? ORDER BY source_row_number ASC",
                    rs -> {
                        String field = rs.getString(1);
                        String val = readText(rs.getObject(2));
                        if (field == null || val == null) return;
                        UUID recordId = asUuid(rs.getObject(3));
                        int rowNum = rs.getInt(4);

                        counts.computeIfAbsent(field, ignored -> new HashMap<>())
                                .merge(val, 1L, Long::sum);
                        List<CmdbLookupResolver.Candidate> list = rawCandidates
                                .computeIfAbsent(field, ignored -> new HashMap<>())
                                .computeIfAbsent(val, ignored -> new ArrayList<>(2));
                        if (list.size() < MAX_CANDIDATE_REFERENCES) {
                            list.add(new CmdbLookupResolver.Candidate(recordId, rowNum));
                        }
                    },
                    versionId
            );

            Map<String, Map<String, CmdbLookupResolver.MatchSet>> finalized = new HashMap<>();
            for (var fieldEntry : rawCandidates.entrySet()) {
                String field = fieldEntry.getKey();
                Map<String, CmdbLookupResolver.MatchSet> byValue = new HashMap<>(fieldEntry.getValue().size() * 2);
                Map<String, Long> fieldCounts = counts.getOrDefault(field, Map.of());
                for (var valEntry : fieldEntry.getValue().entrySet()) {
                    String val = valEntry.getKey();
                    List<CmdbLookupResolver.Candidate> candidates = valEntry.getValue();
                    long total = fieldCounts.getOrDefault(val, (long) candidates.size());
                    if (total == 1L && candidates.size() == 1) {
                        byValue.put(val, CmdbLookupResolver.MatchSet.matched(candidates.getFirst()));
                    } else {
                        byValue.put(val, CmdbLookupResolver.MatchSet.ambiguous(total, Collections.unmodifiableList(candidates)));
                    }
                }
                finalized.put(field, Collections.unmodifiableMap(byValue));
            }
            lookupsByVersion.put(versionId, Collections.unmodifiableMap(finalized));

            List<CmdbRecord> versionRecords = cmdbRecords.findByVersionIdOrderBySourceRowNumber(versionId);
            for (CmdbRecord rec : versionRecords) {
                recordsById.put(rec.getId(), rec);
            }
            long vMs = Math.max(0L, (System.nanoTime() - vStart) / 1_000_000L);
            log.info("operation=cmdb.universal_cache.prime_version reportType={} versionId={} records={} fields={} durationMs={}",
                    run.getReportType(), versionId, versionRecords.size(), finalized.size(), vMs);
        }

        long totalMs = Math.max(0L, (System.nanoTime() - started) / 1_000_000L);
        log.info("operation=cmdb.universal_cache.primed runId={} reportType={} versions={} totalRecords={} durationMs={}",
                run.getId(), run.getReportType(), versionIds.size(), recordsById.size(), totalMs);
        return new PrimedCache(
                Collections.unmodifiableMap(lookupsByVersion),
                Collections.unmodifiableMap(recordsById),
                normalizer,
                hostnameNormalizer,
                totalMs);
    }

    public static Set<UUID> requiredVersions(EnrichmentRun run) {
        Set<UUID> ids = new LinkedHashSet<>();
        ReportType type = ReportType.valueOf(run.getReportType());
        switch (type) {
            case internal_va -> {
                addIfNonNull(ids, run.getServerVersionId());
                addIfNonNull(ids, run.getNetworkVersionId());
                addIfNonNull(ids, run.getGcpVersionId());
            }
            case verizon_network_pt -> addIfNonNull(ids, run.getNetworkVersionId());
            case appsec_findings_pt -> { }
            default -> addIfNonNull(ids, run.getGcpVersionId());
        }
        addIfNonNull(ids, run.getOwnerEmailMappingVersionId());
        if (type != ReportType.appsec_findings_pt) addIfNonNull(ids, run.getApplicationInventoryVersionId());
        return ids;
    }

    private static void addIfNonNull(Set<UUID> set, UUID id) {
        if (id != null) set.add(id);
    }

    private static UUID asUuid(Object value) {
        if (value instanceof UUID uuid) return uuid;
        if (value instanceof byte[] bytes && bytes.length == 16) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            return new UUID(buffer.getLong(), buffer.getLong());
        }
        return UUID.fromString(Objects.toString(value));
    }

    private static String readText(Object value) {
        if (value == null) return null;
        if (value instanceof Clob clob) {
            try {
                return clob.getSubString(1, Math.toIntExact(clob.length()));
            } catch (SQLException | ArithmeticException failure) {
                throw new IllegalStateException("Unable to read normalized CMDB lookup text", failure);
            }
        }
        return value.toString();
    }

    /**
     * Immutable, thread-safe snapshot of CMDB lookups and records for one enrichment run.
     */
    public static final class PrimedCache {
        private final Map<UUID, Map<String, Map<String, CmdbLookupResolver.MatchSet>>> lookupsByVersion;
        private final Map<UUID, CmdbRecord> recordsById;
        private final Map<UUID, Set<String>> fqdnLabels;
        private final CmdbLookupNormalizer normalizer;
        private final HostnameNormalizer hostnameNormalizer;
        private final long primeDurationMs;
        private final AtomicLong hits = new AtomicLong(0);
        private final AtomicLong misses = new AtomicLong(0);

        private PrimedCache(
                Map<UUID, Map<String, Map<String, CmdbLookupResolver.MatchSet>>> lookupsByVersion,
                Map<UUID, CmdbRecord> recordsById,
                CmdbLookupNormalizer normalizer,
                HostnameNormalizer hostnameNormalizer,
                long primeDurationMs) {
            this.lookupsByVersion = lookupsByVersion;
            Map<UUID, Set<String>> labels = new HashMap<>();
            lookupsByVersion.forEach((id, lookup) -> {
                Set<String> theseLabels = new HashSet<>();
                for (String fqdn : lookup.getOrDefault("FQDN", Map.of()).keySet()) {
                    int dot = fqdn.indexOf('.');
                    if (dot >= 0) theseLabels.add(fqdn.substring(0, dot));
                }
                labels.put(id, theseLabels);
            });
            this.fqdnLabels = labels;
            this.recordsById = recordsById;
            this.normalizer = normalizer;
            this.hostnameNormalizer = hostnameNormalizer;
            this.primeDurationMs = primeDurationMs;
        }

        public Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> resolveTargets(
                UUID versionId, Collection<CmdbLookupResolver.TargetInput> inputs) {
            if (versionId == null || inputs == null || inputs.isEmpty()) return Map.of();
            Map<String, Map<String, CmdbLookupResolver.MatchSet>> versionLookups = lookupsByVersion.get(versionId);
            if (versionLookups == null || versionLookups.isEmpty()) {
                Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> empty = new LinkedHashMap<>();
                for (CmdbLookupResolver.TargetInput input : inputs) {
                    misses.incrementAndGet();
                    empty.put(input, new CmdbLookupResolver.TargetMatch(CmdbLookupResolver.MatchSet.unmatched(), null));
                }
                return empty;
            }

            Map<String, CmdbLookupResolver.MatchSet> ipMap = versionLookups.getOrDefault("IP Address", Map.of());
            Map<String, CmdbLookupResolver.MatchSet> hostMap = versionLookups.getOrDefault("Hostname", Map.of());
            Map<String, CmdbLookupResolver.MatchSet> fqdnMap = versionLookups.getOrDefault("FQDN", Map.of());
            Map<String, CmdbLookupResolver.MatchSet> labelMap = versionLookups.getOrDefault("HostShortLabel", Map.of());

            Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> result = new LinkedHashMap<>(inputs.size() * 2);
            for (CmdbLookupResolver.TargetInput input : inputs) {
                if (input.target() == null || input.target().isBlank()) {
                    result.put(input, new CmdbLookupResolver.TargetMatch(CmdbLookupResolver.MatchSet.unmatched(), null));
                    continue;
                }
                if ("IP".equals(input.targetType())) {
                    String val = normalizer.normalize("IP Address", input.target().trim());
                    CmdbLookupResolver.MatchSet match = val == null
                            ? CmdbLookupResolver.MatchSet.unmatched()
                            : ipMap.getOrDefault(val, CmdbLookupResolver.MatchSet.unmatched());
                    recordStat(match);
                    result.put(input, new CmdbLookupResolver.TargetMatch(match, "UNMATCHED".equals(match.status()) ? null : "EXACT_IP"));
                    continue;
                }
                String norm = HostnameMatcher.normalize(input.target());
                if (norm == null) {
                    result.put(input, new CmdbLookupResolver.TargetMatch(CmdbLookupResolver.MatchSet.unmatched(), null));
                    continue;
                }
                CmdbLookupResolver.MatchSet match = hostMap.getOrDefault(norm, CmdbLookupResolver.MatchSet.unmatched());
                String method = "UNMATCHED".equals(match.status()) ? null : "EXACT_HOST";
                if ("UNMATCHED".equals(match.status())) {
                    match = fqdnMap.getOrDefault(norm, CmdbLookupResolver.MatchSet.unmatched());
                    if (!"UNMATCHED".equals(match.status())) method = "EXACT_FQDN";
                }
                if ("UNMATCHED".equals(match.status()) && HostnameMatcher.isShortHostname(norm)) {
                    match = labelMap.getOrDefault(norm, CmdbLookupResolver.MatchSet.unmatched());
                    if (!"UNMATCHED".equals(match.status())) method = "CONFIGURED_FQDN_TO_HOST";
                } else if ("UNMATCHED".equals(match.status()) && HostnameMatcher.isFqdn(norm)) {
                    String configuredHost = hostnameNormalizer.registrableHost(norm);
                    String firstLabel = HostnameMatcher.firstLabel(norm);
                    boolean conflictingFqdn = fqdnLabels.getOrDefault(versionId, Set.of()).contains(firstLabel);
                    String fallbackHost = configuredHost != null ? configuredHost
                            : (conflictingFqdn ? null : firstLabel);
                    if (fallbackHost != null) {
                        CmdbLookupResolver.MatchSet candidate = hostMap.getOrDefault(
                                fallbackHost, CmdbLookupResolver.MatchSet.unmatched());
                        if (!"UNMATCHED".equals(candidate.status())) {
                            match = candidate;
                            method = "CONFIGURED_FQDN_TO_HOST";
                        }
                    }
                }
                recordStat(match);
                result.put(input, new CmdbLookupResolver.TargetMatch(match, method));
            }
            return result;
        }

        public Map<String, CmdbLookupResolver.MatchSet> resolve(
                UUID versionId, String field, Collection<String> normalizedValues) {
            if (versionId == null || normalizedValues == null || normalizedValues.isEmpty()) return Map.of();
            Map<String, CmdbLookupResolver.MatchSet> fieldMap = lookupsByVersion
                    .getOrDefault(versionId, Map.of())
                    .getOrDefault(field, Map.of());
            Map<String, CmdbLookupResolver.MatchSet> result = new LinkedHashMap<>(normalizedValues.size() * 2);
            for (String value : normalizedValues) {
                if (value == null || value.isBlank()) continue;
                CmdbLookupResolver.MatchSet match = fieldMap.getOrDefault(value, CmdbLookupResolver.MatchSet.unmatched());
                recordStat(match);
                result.put(value, match);
            }
            return result;
        }

        public Map<UUID, CmdbRecord> getRecords(Collection<UUID> ids) {
            if (ids == null || ids.isEmpty()) return Map.of();
            Map<UUID, CmdbRecord> result = new HashMap<>(ids.size() * 2);
            for (UUID id : ids) {
                CmdbRecord rec = recordsById.get(id);
                if (rec != null) result.put(id, rec);
            }
            return result;
        }

        private void recordStat(CmdbLookupResolver.MatchSet match) {
            if ("UNMATCHED".equals(match.status())) misses.incrementAndGet();
            else hits.incrementAndGet();
        }

        public long getPrimeDurationMs() { return primeDurationMs; }
        public long getHits() { return hits.get(); }
        public long getMisses() { return misses.get(); }
        public int getRecordCount() { return recordsById.size(); }

        public void logStatistics(UUID runId, String reportType) {
            long h = hits.get();
            long m = misses.get();
            long total = h + m;
            double rate = total == 0 ? 0.0 : (h * 100.0) / total;
            log.info("operation=cmdb.universal_cache.stats runId={} reportType={} records={} hits={} misses={} hitRatePct={} primeDurationMs={}",
                    runId, reportType, recordsById.size(), h, m, String.format(Locale.ROOT, "%.2f", rate), primeDurationMs);
        }
    }
}
