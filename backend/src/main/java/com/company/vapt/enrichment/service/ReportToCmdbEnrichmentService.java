package com.company.vapt.enrichment.service;

import com.company.vapt.enrichment.cache.UniversalCmdbCache;
import com.company.vapt.enrichment.engine.ParallelEnrichmentEngine;
import com.company.vapt.enrichment.persistence.BulkEnrichmentWriter;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import com.company.vapt.ingestion.repository.ReportImportRecordRepository;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.common.database.DatabaseCapabilities;
import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.enrichment.entity.ReportRecordEnrichment;
import com.company.vapt.ingestion.service.ImportProcessingException;
import com.company.vapt.ingestion.entity.ReportImportRecord;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Runs version-pinned matching in bounded report-row chunks according to the
 * VAPT specification.
 */
@Service
public class ReportToCmdbEnrichmentService {
    private static final Logger log = LoggerFactory.getLogger(ReportToCmdbEnrichmentService.class);
    private static final String UNIDENTIFIED = "Unidentified";
    private final EnrichmentRunCoordinator coordinator;
    private final EnrichmentRunRepository runs;
    private final ReportImportRecordRepository reportRecords;
    private final CmdbRecordRepository cmdbRecords;
    private final CmdbLookupIndexService indexService;
    private final CmdbLookupResolver lookupResolver;
    private final CmdbLookupNormalizer normalizer;
    private final HostnameNormalizer hostnameNormalizer;
    private final TargetClassifier targetClassifier;
    private final EnrichmentResultPersistenceService resultPersistence;
    private final EnrichmentRunFinalizer finalizer;
    private final PerformanceTimer performanceTimer;
    private final MeterRegistry meterRegistry;
    private final UniversalCmdbCache universalCmdbCache;
    private final ParallelEnrichmentEngine parallelEngine;
    private final BulkEnrichmentWriter bulkWriter;
    private final DatabaseCapabilities dbCapabilities;
    private final ObjectMapper json = JsonMapper.builder().build();

    public ReportToCmdbEnrichmentService(EnrichmentRunCoordinator coordinator, EnrichmentRunRepository runs,
            ReportImportRecordRepository reportRecords,
            CmdbRecordRepository cmdbRecords, CmdbLookupIndexService indexService,
            CmdbLookupResolver lookupResolver, CmdbLookupNormalizer normalizer,
            HostnameNormalizer hostnameNormalizer, TargetClassifier targetClassifier,
            EnrichmentResultPersistenceService resultPersistence, EnrichmentRunFinalizer finalizer,
            PerformanceTimer performanceTimer, MeterRegistry meterRegistry,
            UniversalCmdbCache universalCmdbCache, ParallelEnrichmentEngine parallelEngine,
            BulkEnrichmentWriter bulkWriter, DatabaseCapabilities dbCapabilities) {
        this.coordinator = coordinator;
        this.runs = runs;
        this.reportRecords = reportRecords;
        this.cmdbRecords = cmdbRecords;
        this.indexService = indexService;
        this.lookupResolver = lookupResolver;
        this.normalizer = normalizer;
        this.hostnameNormalizer = hostnameNormalizer;
        this.targetClassifier = targetClassifier;
        this.resultPersistence = resultPersistence;
        this.finalizer = finalizer;
        this.performanceTimer = performanceTimer;
        this.meterRegistry = meterRegistry;
        this.universalCmdbCache = universalCmdbCache;
        this.parallelEngine = parallelEngine;
        this.bulkWriter = bulkWriter;
        this.dbCapabilities = dbCapabilities;
    }

    /** Called by the import state machine while the batch is at ENRICHING. */
    public EnrichmentRun enrichNewImport(UUID batchId, String sectionId, String actor) {
        EnrichmentRun run = coordinator.start(batchId, sectionId, actor);
        if ("FAILED".equals(run.getStatus())) {
            countRun(sectionId, "FAILURE");
            throw new ImportProcessingException("ENRICHING", run.getDiagnosticCode(), run.getDiagnosticMessage());
        }
        execute(run);
        EnrichmentRun completed = runs.findById(run.getId()).orElseThrow();
        if (!"COMPLETED".equals(completed.getStatus())) {
            throw new ImportProcessingException("ENRICHING", completed.getDiagnosticCode(),
                    completed.getDiagnosticMessage());
        }
        return completed;
    }

    private void execute(EnrichmentRun run) {
        String previousRunId = MDC.get("runId");
        String previousBatchId = MDC.get("batchId");
        String previousReportType = MDC.get("reportType");
        MDC.put("runId", run.getId().toString());
        MDC.put("batchId", run.getImportBatch().getId().toString());
        MDC.put("reportType", run.getReportType());
        String stage = "SERVER_MATCH";
        Map<String, Long> durations = new LinkedHashMap<>();
        long[] stageStarted = { System.nanoTime() };
        long overallStarted = System.nanoTime();
        int chunkSize = dbCapabilities.getOptimalChunkSize();
        log.info("operation=report.enrichment event=started status=RUNNING runId={} batchId={} reportType={} serverVersionId={} networkVersionId={} gcpVersionId={} ownerEmailMappingVersionId={} applicationInventoryVersionId={} database={} chunkSize={} threads={}",
                run.getId(), run.getImportBatch().getId(), run.getReportType(), run.getServerVersionId(),
                run.getNetworkVersionId(), run.getGcpVersionId(), run.getOwnerEmailMappingVersionId(),
                run.getApplicationInventoryVersionId(), dbCapabilities.getType(), chunkSize, dbCapabilities.getOptimalEnrichmentThreads());
        String failedStage = null;
        UniversalCmdbCache.PrimedCache primedCache = null;
        try {
            stage = "CACHE_PRIME";
            for (UUID versionId : UniversalCmdbCache.requiredVersions(run)) {
                indexService.ensureIndexed(versionId);
            }

            primedCache = universalCmdbCache.prime(run);
            accumulate(durations, "CACHE_PRIME", stageStarted);

            int lastRow = 0;
            final UniversalCmdbCache.PrimedCache activeCache = primedCache;
            while (true) {
                stage = "LOAD_SOURCE_ROWS";
                List<ReportImportRecord> page = reportRecords
                        .findByImportBatchIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                                run.getImportBatch().getId(), lastRow,
                                org.springframework.data.domain.PageRequest.of(0, dbCapabilities.getEnrichmentPageSize()));
                accumulate(durations, "LOAD_SOURCE_ROWS", stageStarted);
                if (page.isEmpty()) break;
                lastRow = page.getLast().getSourceRowNumber();
                stage = "PARALLEL_ENRICH";
                List<ChunkOutput> chunkOutputs = parallelEngine.processInParallel(
                        run.getReportType(), page,
                        chunk -> enrichChunk(run, chunk, activeCache));
                List<ReportRecordEnrichment> entities = new ArrayList<>(page.size());
                long pageMatched = 0L;
                long pageUnmatched = 0L;
                long pageAmbiguous = 0L;
                for (ChunkOutput out : chunkOutputs) {
                    entities.addAll(out.entities());
                    pageMatched += out.matched();
                    pageUnmatched += out.unmatched();
                    pageAmbiguous += out.ambiguous();
                }
                accumulate(durations, "PARALLEL_ENRICH", stageStarted);

                stage = "BULK_WRITE";
                bulkWriter.writeAll(run.getId(), entities, pageMatched, pageUnmatched, pageAmbiguous);
                countRows(run.getReportType(), pageMatched, pageUnmatched, pageAmbiguous);
                accumulate(durations, "BULK_WRITE", stageStarted);
            }

            finalizer.complete(run.getId(), durations);
            primedCache.logStatistics(run.getId(), run.getReportType());
            countRun(run.getReportType(), "SUCCESS");
            EnrichmentRun completedRun = runs.findById(run.getId()).orElse(run);
            long totalMs = Math.max(0L, (System.nanoTime() - overallStarted) / 1_000_000L);
            log.info("operation=report.enrichment event=completed status=SUCCESS runId={} batchId={} reportType={} processed={} matched={} unmatched={} ambiguous={} cachePrimeMs={} enrichMs={} writeMs={} durationMs={}",
                    run.getId(), run.getImportBatch().getId(), run.getReportType(), completedRun.getProcessedRows(),
                    completedRun.getMatchedRows(), completedRun.getUnmatchedRows(), completedRun.getAmbiguousRows(),
                    durations.getOrDefault("CACHE_PRIME", 0L),
                    durations.getOrDefault("PARALLEL_ENRICH", 0L),
                    durations.getOrDefault("BULK_WRITE", 0L),
                    totalMs);
            performanceTimer.recordDuration("import.cmdb_enrichment", "TOTAL", "SUCCESS",
                    Duration.ofNanos(Math.max(0, System.nanoTime() - overallStarted)));
        } catch (Exception failure) {
            if (primedCache != null) primedCache.logStatistics(run.getId(), run.getReportType());
            failedStage = stage;
            long elapsedMs = Math.max(0, (System.nanoTime() - stageStarted[0]) / 1_000_000);
            durations.merge(stage, elapsedMs, Long::sum);
            performanceTimer.recordDuration("import.cmdb_enrichment", stage, "FAILURE", Duration.ofMillis(elapsedMs));
            String code = "ENRICHMENT_PROCESSING_FAILED";
            String safeMessage = "Report-to-CMDB enrichment failed; the previous active report import was retained.";
            try {
                finalizer.fail(run.getId(), code, safeMessage);
            } catch (Exception auditFailure) {
                try {
                    finalizer.markFailedWithoutAudit(run.getId(), "ENRICHMENT_AUDIT_PERSISTENCE_FAILED", safeMessage);
                } catch (Exception statusFailure) {
                    log.error("operation=report.enrichment_failure_persistence event=failed status=UNRECORDED runId={} batchId={} reportType={} correlationId={} errorType={}",
                            run.getId(), run.getImportBatch().getId(), run.getReportType(), run.getCorrelationId(),
                            statusFailure.getClass().getSimpleName());
                }
                log.error("Enrichment failure audit could not be persisted: runId={} correlationId={}",
                        run.getId(), run.getCorrelationId());
            }
            countRun(run.getReportType(), "FAILURE");
            performanceTimer.recordDuration("import.cmdb_enrichment", "TOTAL", "FAILURE",
                    Duration.ofNanos(Math.max(0, System.nanoTime() - overallStarted)));
            Throwable root = failure;
            while (root.getCause() != null && root.getCause() != root)
                root = root.getCause();
            String failureFrames = java.util.Arrays.stream(failure.getStackTrace()).limit(8)
                    .map(StackTraceElement::toString).collect(java.util.stream.Collectors.joining(" <- "));
            log.error(
                    "Report enrichment failed: runId={} section={} stage={} diagnostic={} failureType={} rootType={} correlationId={}",
                    run.getId(), run.getReportType(), stage, code, failure.getClass().getSimpleName(),
                    root.getClass().getSimpleName(), run.getCorrelationId());
            log.error("Enrichment failure frames: {}", failureFrames);
            throw new ImportProcessingException("ENRICHING", code, safeMessage, failure);
        } finally {
            for (Map.Entry<String, Long> duration : durations.entrySet()) {
                performanceTimer.recordDuration("import.cmdb_enrichment.stage", duration.getKey(),
                        duration.getKey().equals(failedStage) ? "FAILURE" : "SUCCESS",
                        Duration.ofMillis(duration.getValue()));
            }
            restoreMdc("runId", previousRunId);
            restoreMdc("batchId", previousBatchId);
            restoreMdc("reportType", previousReportType);
        }
    }

    private void restoreMdc(String key, String value) {
        if (value == null) MDC.remove(key); else MDC.put(key, value);
    }

    private void recordLookup(Map<String, LookupSummary> summaries, String dataset, int inputKeys, long startedNanos) {
        LookupSummary summary = summaries.computeIfAbsent(dataset, ignored -> new LookupSummary());
        summary.calls++;
        summary.inputKeys += inputKeys;
        summary.durationNanos += Math.max(0, System.nanoTime() - startedNanos);
    }

    private UUID versionFor(EnrichmentRun run, String dataset) {
        return switch (dataset) {
            case "SERVER" -> run.getServerVersionId();
            case "NETWORK" -> run.getNetworkVersionId();
            case "GCP" -> run.getGcpVersionId();
            case "OWNER_EMAIL_MAPPING" -> run.getOwnerEmailMappingVersionId();
            case "APPLICATION_INVENTORY" -> run.getApplicationInventoryVersionId();
            default -> null;
        };
    }

    private static final class LookupSummary {
        private long calls;
        private long inputKeys;
        private long durationNanos;
    }

    private Work resolveInternalVa(SourceContext context,
            Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> serverTargets,
            Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> networkTargets,
            Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> gcpTargets) {
        Work work = new Work(context);
        if (context.target == null || context.target.isBlank()) {
            work.serverMatch = CmdbLookupResolver.MatchSet.unmatched();
            work.reason = "MISSING_TARGET";
            work.asset = UNIDENTIFIED;
            return work;
        }
        CmdbLookupResolver.TargetInput target = new CmdbLookupResolver.TargetInput(context.target, context.targetType);
        CmdbLookupResolver.TargetMatch serverResolved = serverTargets.get(target);
        CmdbLookupResolver.TargetMatch networkResolved = networkTargets.get(target);
        CmdbLookupResolver.TargetMatch gcpResolved = gcpTargets.get(target);
        CmdbLookupResolver.MatchSet serverMatch = serverResolved == null ? CmdbLookupResolver.MatchSet.unmatched() : serverResolved.match();
        CmdbLookupResolver.MatchSet netMatch = networkResolved == null ? CmdbLookupResolver.MatchSet.unmatched() : networkResolved.match();
        CmdbLookupResolver.MatchSet gcpMatch = gcpResolved == null ? CmdbLookupResolver.MatchSet.unmatched() : gcpResolved.match();

        boolean serverHit = serverMatch.uniqueCandidate() != null;
        boolean netHit = netMatch.uniqueCandidate() != null;
        boolean gcpHit = gcpMatch.uniqueCandidate() != null;
        int count = (serverHit ? 1 : 0) + (netHit ? 1 : 0) + (gcpHit ? 1 : 0);

        if (count == 1) {
            if (serverHit) {
                work.serverMatch = serverMatch;
                work.asset = "Server";
                work.matchMethod = serverResolved != null && serverResolved.matchMethod() != null ? serverResolved.matchMethod() : "SERVER_SERVER_MATCH";
            } else if (netHit) {
                work.serverMatch = netMatch;
                work.asset = "Network";
                work.matchMethod = networkResolved != null && networkResolved.matchMethod() != null ? networkResolved.matchMethod() : "NETWORK_MATCH";
            } else {
                work.serverMatch = gcpMatch;
                work.asset = "GCP/Cloud";
                work.matchMethod = gcpResolved != null && gcpResolved.matchMethod() != null ? gcpResolved.matchMethod() : "GCP_CLOUD_MATCH";
            }
        } else if (count > 1) {
            work.serverMatch = CmdbLookupResolver.MatchSet.ambiguous(count, List.of());
            work.asset = UNIDENTIFIED;
            work.reason = "MULTIPLE_ASSET_MATCHES";
        } else {
            work.serverMatch = CmdbLookupResolver.MatchSet.unmatched();
            work.asset = UNIDENTIFIED;
            work.reason = "NO_ASSET_MATCH";
        }
        return work;
    }

    private Work resolveSingleInventory(SourceContext context,
            Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> targetMatches) {
        Work work = new Work(context);
        work.asset = null;
        if (context.target == null || context.target.isBlank()) {
            work.serverMatch = CmdbLookupResolver.MatchSet.unmatched();
            work.reason = "MISSING_TARGET";
            return work;
        }
        CmdbLookupResolver.TargetMatch resolved = targetMatches.get(
                new CmdbLookupResolver.TargetInput(context.target, context.targetType));
        work.serverMatch = resolved == null ? CmdbLookupResolver.MatchSet.unmatched() : resolved.match();
        if (work.serverMatch.uniqueCandidate() != null) {
            work.matchMethod = resolved.matchMethod() != null ? resolved.matchMethod() : "INVENTORY_MATCH";
        } else if ("AMBIGUOUS".equals(work.serverMatch.status())) {
            work.reason = "MULTIPLE_ASSET_MATCHES";
        } else {
            work.reason = "NO_ASSET_MATCH";
        }
        return work;
    }

    /** Reuse the import resolver for distinct open targets or AppSec primary owners. */
    public java.util.function.Function<List<String>,List<String>> mappingResolver(
            com.company.vapt.ingestion.entity.ImportBatch batch, CmdbVersionSnapshot versions) {
        var run = new EnrichmentRun(UUID.randomUUID(),batch,versions.serverVersionId(),versions.networkVersionId(),
                versions.gcpVersionId(),versions.ownerEmailMappingVersionId(),versions.applicationInventoryVersionId(),
                "SYSTEM","CMDB_REFRESH");
        for (UUID id : UniversalCmdbCache.requiredVersions(run)) indexService.ensureIndexed(id);
        var cache = universalCmdbCache.prime(run);
        boolean appsec = "appsec_findings_pt".equals(run.getReportType());
        return keys -> {
            List<ReportImportRecord> rows = new ArrayList<>(keys.size());
            for(String key : keys) rows.add(new ReportImportRecord(batch,rows.size()+1,key,
                    json.writeValueAsString(Map.of(appsec?"Primary Owner":"Targets",key))));
            return enrichChunk(run,rows,cache).entities().stream().map(ReportRecordEnrichment::getEnrichedValuesJson).toList();
        };
    }

    private ChunkOutput enrichChunk(
            EnrichmentRun run,
            List<ReportImportRecord> sourceChunk,
            UniversalCmdbCache.PrimedCache primedCache) {
        String sectionId = run.getReportType();
        List<SourceContext> contexts = sourceChunk.stream().map(this::context).toList();
        Set<CmdbLookupResolver.TargetInput> targetInputs = contexts.stream()
                .map(c -> new CmdbLookupResolver.TargetInput(c.target, c.targetType))
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));

        Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> serverTargets = Map.of();
        Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> networkTargets = Map.of();
        Map<CmdbLookupResolver.TargetInput, CmdbLookupResolver.TargetMatch> gcpTargets = Map.of();

        if ("internal_va".equals(sectionId)) {
            serverTargets = primedCache.resolveTargets(run.getServerVersionId(), targetInputs);
            networkTargets = primedCache.resolveTargets(run.getNetworkVersionId(), targetInputs);
            gcpTargets = primedCache.resolveTargets(run.getGcpVersionId(), targetInputs);
        } else if (!"appsec_findings_pt".equals(sectionId)) {
            UUID targetVersionId = "verizon_network_pt".equals(sectionId) ? run.getNetworkVersionId()
                    : run.getGcpVersionId();
            serverTargets = primedCache.resolveTargets(targetVersionId, targetInputs);
        }

        Map<UUID, Map<String, Object>> decodedRecords = new HashMap<>();
        List<Work> work = new ArrayList<>(contexts.size());
        if ("appsec_findings_pt".equals(sectionId)) {
            for (SourceContext context : contexts) {
                work.add(new Work(context));
            }
        } else if ("internal_va".equals(sectionId)) {
            for (SourceContext context : contexts) {
                Work item = resolveInternalVa(context, serverTargets, networkTargets, gcpTargets);
                // Classification is independent of the CMDB lookup used for ownership.
                if (targetClassifier.isEucTarget(context.target)) {
                    item.asset = "EUC";
                    if ("UNMATCHED".equals(item.serverMatch.status())) item.matchMethod = "EUC_PREFIX";
                }
                work.add(item);
            }
            Map<UUID, CmdbRecord> invData = loadRecords(work, "server", primedCache);
            for (Work item : work) {
                if (item.serverMatch.uniqueCandidate() != null) {
                    item.server = decodedRecords.computeIfAbsent(item.serverMatch.uniqueCandidate().recordId(), id -> decodeRecord(invData.get(id)));
                }
            }
        } else {
            for (SourceContext context : contexts) {
                work.add(resolveSingleInventory(context, serverTargets));
            }
            Map<UUID, CmdbRecord> invData = loadRecords(work, "server", primedCache);
            for (Work item : work) {
                if (item.serverMatch.uniqueCandidate() != null) {
                    item.server = decodedRecords.computeIfAbsent(item.serverMatch.uniqueCandidate().recordId(), id -> decodeRecord(invData.get(id)));
                }
            }
        }

        Set<String> ownerValues = new HashSet<>();
        for (Work item : work) {
            String owner = "appsec_findings_pt".equals(sectionId)
                    ? item.context.sourceValues.get("Primary Owner")
                    : field(item.server, "OwnedBy");
            item.ownerReference = normalizer.normalize("Preferred Name", owner);
            if (item.ownerReference != null) ownerValues.add(item.ownerReference);
        }
        Map<String, CmdbLookupResolver.MatchSet> owners = run.getOwnerEmailMappingVersionId() != null
                ? primedCache.resolve(run.getOwnerEmailMappingVersionId(), "Preferred Name", ownerValues)
                : Map.of();
        for (Work item : work) {
            item.ownerMatch = item.ownerReference == null
                    ? CmdbLookupResolver.MatchSet.unmatched()
                    : owners.getOrDefault(item.ownerReference, CmdbLookupResolver.MatchSet.unmatched());
            if ("appsec_findings_pt".equals(sectionId)) {
                item.serverMatch = item.ownerMatch;
                if ("MATCHED".equals(item.ownerMatch.status())) item.matchMethod = "OWNER_EMAIL_MAPPING_OWNER_MATCH";
                else item.reason = "NO_OWNER_MATCH";
            }
        }
        Map<UUID, CmdbRecord> ownerEmailMappingData = loadRecords(work, "owner", primedCache);
        for (Work item : work) {
            if (item.ownerMatch.uniqueCandidate() != null) {
                item.ownerEmailMapping = decodedRecords.computeIfAbsent(item.ownerMatch.uniqueCandidate().recordId(), id -> decodeRecord(ownerEmailMappingData.get(id)));
            }
        }

        // Resolve hierarchy names against the same pinned directory as the primary owner.
        // Only touch decoded owner records once per chunk, never the shared cache.
        if (run.getOwnerEmailMappingVersionId()!=null && !ownerEmailMappingData.isEmpty()) {
            Set<String> names=new HashSet<>();
            for (UUID id:ownerEmailMappingData.keySet()) {
                for (String level:List.of("CM5","CM6")) {
                    String raw=field(decodedRecords.get(id),level);
                    if (raw==null || raw.contains("@") || UNIDENTIFIED.equalsIgnoreCase(raw.trim())) continue;
                    String key=normalizer.normalize("Preferred Name",raw);
                    if (key!=null) names.add(key);
                }
            }
            if(!names.isEmpty()){
                var matches=primedCache.resolve(run.getOwnerEmailMappingVersionId(),"Preferred Name",names);
                Set<UUID> ids=new HashSet<>();
                for (var match:matches.values()) if(match.uniqueCandidate()!=null) ids.add(match.uniqueCandidate().recordId());
                var records=primedCache.getRecords(ids);
                for(UUID id:ownerEmailMappingData.keySet()){
                    var mapping=decodedRecords.get(id);
                    for(String level:List.of("CM5","CM6")){
                        String raw=field(mapping,level);
                        if(raw==null || raw.contains("@") || UNIDENTIFIED.equalsIgnoreCase(raw.trim())) continue;
                        String key=normalizer.normalize("Preferred Name",raw);
                        var match=key==null?null:matches.get(key);
                        if(match==null) continue;
                        if("AMBIGUOUS".equals(match.status())) mapping.put(level,UNIDENTIFIED);
                        if(match.uniqueCandidate()==null) continue;
                        UUID person=match.uniqueCandidate().recordId();
                        String address=field(decodedRecords.computeIfAbsent(person,k->decodeRecord(records.get(k))),"Email");
                        if(address!=null && address.contains("@")) mapping.put(level,address.trim());
                    }
                }
            }
        }

        if (!"appsec_findings_pt".equals(sectionId) && run.getApplicationInventoryVersionId() != null) {
            Set<String> appIds = new HashSet<>();
            for (Work item : work) {
                String appId = field(item.server, "Application ID");
                item.applicationReference = normalizer.normalize("ApplicationId", appId);
                if (item.applicationReference != null) appIds.add(item.applicationReference);
            }
            Map<String, CmdbLookupResolver.MatchSet> applications = primedCache.resolve(
                    run.getApplicationInventoryVersionId(), "ApplicationId", appIds);
            for (Work item : work) {
                item.applicationMatch = item.applicationReference == null
                        ? CmdbLookupResolver.MatchSet.unmatched()
                        : applications.getOrDefault(item.applicationReference, CmdbLookupResolver.MatchSet.unmatched());
            }
            Map<UUID, CmdbRecord> appData = loadRecords(work, "application", primedCache);
            for (Work item : work) {
                if (item.applicationMatch.uniqueCandidate() != null) {
                    item.applicationInventory = decodedRecords.computeIfAbsent(item.applicationMatch.uniqueCandidate().recordId(), id -> decodeRecord(appData.get(id)));
                }
            }
        }

        List<ReportRecordEnrichment> output = work.stream().map(item -> toEntity(run, item)).toList();
        long matched = work.stream().filter(w -> "MATCHED".equals(w.serverMatch.status())).count();
        long ambiguous = work.stream().filter(w -> "AMBIGUOUS".equals(w.serverMatch.status())).count();
        long unmatched = work.size() - matched - ambiguous;
        return new ChunkOutput(output, matched, unmatched, ambiguous);
    }

    private Map<UUID, CmdbRecord> loadRecords(List<Work> work, String which, UniversalCmdbCache.PrimedCache primedCache) {
        Set<UUID> ids = new HashSet<>();
        for (Work item : work) {
            CmdbLookupResolver.MatchSet match = switch (which) {
                case "server" -> item.serverMatch;
                case "owner" -> item.ownerMatch;
                default -> item.applicationMatch;
            };
            if (match != null && match.uniqueCandidate() != null)
                ids.add(match.uniqueCandidate().recordId());
        }
        return primedCache.getRecords(ids);
    }

    private record ChunkOutput(List<ReportRecordEnrichment> entities, long matched, long unmatched, long ambiguous) { }

    private SourceContext context(ReportImportRecord record) {
        Map<String, String> values = readStringMap(record.getSourceValues());
        String target = values.get("Targets");
        return new SourceContext(record, values, target, targetClassifier.classify(target));
    }

    private ReportRecordEnrichment toEntity(EnrichmentRun run, Work item) {
        Map<String, Object> server = item.server;
        String appName = field(server, "Tu_AppName");
        String applicationNameStatus = "MATCHED".equals(item.serverMatch.status())
                ? (appName == null || appName.isBlank() ? "MISSING_APPLICATION_NAME" : "AVAILABLE")
                : null;
        String display = "appsec_findings_pt".equals(run.getReportType())
                ? fallback(item.context.sourceValues.get("Primary Owner"), UNIDENTIFIED)
                : ("MATCHED".equals(item.serverMatch.status()) ? fallback(appName, UNIDENTIFIED) : UNIDENTIFIED);

        Map<String, Object> enriched = new LinkedHashMap<>();
        Map<String, Object> inventoryValues = serverValues(server, appName);
        enriched.put("server", inventoryValues);
        enriched.put("ownerEmailMapping", ownerEmailMappingValues(item.ownerEmailMapping));
        enriched.put("applicationInventory", applicationInventoryValues(item.applicationInventory));
        enriched.put("asset", item.asset);
        enriched.put("publicFacingApplication", inventoryValues.get("Public Facing Application"));
        enriched.put("applicationDisplay", display);
        enriched.put("applicationNameStatus", applicationNameStatus);
        enriched.put("targetType",
                "appsec_findings_pt".equals(run.getReportType()) ? "OWNER" : item.context.targetType);
        enriched.put("targetMatchStatus", item.serverMatch.status());
        enriched.put("matchReason", item.reason);
        enriched.put("matchMethod", item.matchMethod);
        enriched.put("ownerResolutionStatus", resolutionStatus(item.ownerMatch, item.serverMatch, item.ownerReference));
        enriched.put("applicationResolutionStatus",
                resolutionStatus(item.applicationMatch, item.serverMatch, item.applicationReference));

        Map<String, Object> candidates = new LinkedHashMap<>();
        candidates.put("serverCandidateCount", item.serverMatch.candidateCount());
        candidates.put("serverCandidateSourceRows", sourceRows(item.serverMatch.candidates()));
        candidates.put("ownerCandidateCount", item.ownerMatch == null ? 0 : item.ownerMatch.candidateCount());
        candidates.put("ownerCandidateSourceRows",
                item.ownerMatch == null ? List.of() : sourceRows(item.ownerMatch.candidates()));
        candidates.put("applicationCandidateCount",
                item.applicationMatch == null ? 0 : item.applicationMatch.candidateCount());
        candidates.put("applicationCandidateSourceRows",
                item.applicationMatch == null ? List.of() : sourceRows(item.applicationMatch.candidates()));
        try {
            String originalTarget = "appsec_findings_pt".equals(run.getReportType())
                    ? item.context.sourceValues.get("Primary Owner")
                    : item.context.target;
            String targetType = "appsec_findings_pt".equals(run.getReportType()) ? "OWNER"
                    : item.context.targetType;
            return new ReportRecordEnrichment(run, item.context.record, 0, originalTarget,
                    targetType, item.serverMatch.status(), item.reason, item.matchMethod, display,
                    applicationNameStatus, resolutionStatus(item.ownerMatch, item.serverMatch, item.ownerReference),
                    resolutionStatus(item.applicationMatch, item.serverMatch, item.applicationReference),
                    json.writeValueAsString(enriched), json.writeValueAsString(candidates));
        } catch (Exception e) {
            throw new IllegalStateException("Could not serialize an enrichment result", e);
        }
    }

    private String resolutionStatus(CmdbLookupResolver.MatchSet resolution, CmdbLookupResolver.MatchSet serverMatch,
            String reference) {
        if (!"MATCHED".equals(serverMatch.status()))
            return "NOT_ATTEMPTED";
        if (reference == null || reference.isBlank())
            return "MISSING_REFERENCE";
        return resolution.status();
    }

    private List<Integer> sourceRows(List<CmdbLookupResolver.Candidate> candidates) {
        return candidates.stream().map(CmdbLookupResolver.Candidate::sourceRowNumber).toList();
    }

    private Map<String, String> readStringMap(String value) {
        try {
            return json.readValue(value, json.getTypeFactory().constructMapType(Map.class, String.class, String.class));
        } catch (Exception e) {
            throw new IllegalStateException("Validated report row could not be read", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> decodeRecord(CmdbRecord record) {
        if (record == null)
            return null;
        try {
            Map<String, Object> payload = json.readValue(record.getValuesJson(),
                    json.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
            Object fields = payload.get("fields");
            Object source = payload.get("source");
            Map<String, Object> result = new LinkedHashMap<>();
            if (fields instanceof Map<?, ?> map)
                map.forEach((k, v) -> result.put(Objects.toString(k), v));
            if (source instanceof Map<?, ?> map)
                result.put("_source", map);
            result.put("_sourceRowNumber", record.getSourceRowNumber());
            return result;
        } catch (Exception e) {
            throw new IllegalStateException("Pinned CMDB row could not be read", e);
        }
    }

    private String field(Map<String, Object> data, String name) {
        if (data == null)
            return null;
        Object value = data.get(name);
        return value == null ? null : value.toString();
    }

    @SuppressWarnings("unchecked")
    private String sourceField(Map<String, Object> data, String name) {
        if (data == null)
            return null;
        Object source = data.get("_source");
        if (!(source instanceof Map<?, ?> values))
            return null;
        String expected = normalizeHeader(name);
        for (var entry : values.entrySet()) {
            if (normalizeHeader(Objects.toString(entry.getKey())).equals(expected))
                return entry.getValue() == null ? null : entry.getValue().toString();
        }
        return null;
    }

    private String normalizeHeader(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private Map<String, Object> ownerEmailMappingValues(Map<String, Object> data) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("Preferred Name", fallback(field(data, "Preferred Name"), UNIDENTIFIED));
        String email = fallback(field(data, "Email"), UNIDENTIFIED);
        map.put("Email", email);
        map.put("CM4", fallback(field(data, "CM4"), UNIDENTIFIED));
        map.put("CM5", fallback(field(data, "CM5"), UNIDENTIFIED));
        map.put("CM6", fallback(field(data, "CM6"), UNIDENTIFIED));
        return map;
    }

    private Map<String, Object> applicationInventoryValues(Map<String, Object> data) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ApplicationId", fallback(field(data, "ApplicationId"), UNIDENTIFIED));
        map.put("Plan Application Owner 1", fallback(field(data, "Plan Application Owner 1"), UNIDENTIFIED));
        map.put("Plan Application Owner 2", fallback(field(data, "Plan Application Owner 2"), UNIDENTIFIED));
        return map;
    }

    private Map<String, Object> serverValues(Map<String, Object> data, String appName) {
        Map<String, Object> selected = new LinkedHashMap<>();
        selected.put("Name", fallback(field(data, "Name"), fallback(sourceField(data, "Name"), UNIDENTIFIED)));
        selected.put("Hostname", fallback(field(data, "Hostname"), UNIDENTIFIED));
        selected.put("IP Address", fallback(field(data, "IP Address"), UNIDENTIFIED));
        selected.put("FQDN", fallback(field(data, "FQDN"), fallback(field(data, "Name"), UNIDENTIFIED)));
        selected.put("Tu_AppName", fallback(appName, UNIDENTIFIED));
        selected.put("Environment", fallback(field(data, "Environment"), UNIDENTIFIED));
        selected.put("OwnedBy", fallback(field(data, "OwnedBy"), UNIDENTIFIED));
        selected.put("Application ID", fallback(field(data, "Application ID"), UNIDENTIFIED));
        selected.put("Public Facing Application",
                fallback(sourceField(data, "Public Facing Application"), UNIDENTIFIED));
        return selected;
    }

    private static String fallback(String val, String def) {
        return val == null || val.isBlank() ? def : val;
    }

    private void accumulate(Map<String, Long> durations, String stage, long[] started) {
        long millis = Math.max(0, (System.nanoTime() - started[0]) / 1_000_000);
        durations.merge(stage, millis, Long::sum);
        started[0] = System.nanoTime();
    }

    private void countRows(String section, long matched, long unmatched, long ambiguous) {
        increment("MATCHED", section, matched);
        increment("UNMATCHED", section, unmatched);
        increment("AMBIGUOUS", section, ambiguous);
    }

    private void countRun(String section, String outcome) {
        meterRegistry.counter("import.enrichment.runs", "section", lowCardinalitySection(section), "result", outcome)
                .increment();
    }

    private void increment(String result, String section, long amount) {
        if (amount > 0)
            meterRegistry.counter("import.enrichment.rows", "section", lowCardinalitySection(section), "result", result)
                    .increment(amount);
    }

    private String lowCardinalitySection(String section) {
        return Set.of("gcp_va", "internal_va", "wiz_va", "verizon_network_pt", "verizon_gcp_pt",
                "appsec_findings_pt").contains(section)
                        ? section
                        : "OTHER";
    }

    private record SourceContext(ReportImportRecord record, Map<String, String> sourceValues, String target,
            String targetType) {
    }

    private static final class Work {
        private final SourceContext context;
        private CmdbLookupResolver.MatchSet serverMatch = CmdbLookupResolver.MatchSet.unmatched();
        private CmdbLookupResolver.MatchSet ownerMatch = CmdbLookupResolver.MatchSet.unmatched();
        private CmdbLookupResolver.MatchSet applicationMatch = CmdbLookupResolver.MatchSet.unmatched();
        private Map<String, Object> server;
        private Map<String, Object> ownerEmailMapping;
        private Map<String, Object> applicationInventory;
        private String ownerReference;
        private String applicationReference;
        private String asset;
        private String reason;
        private String matchMethod;

        private Work(SourceContext context) {
            this.context = context;
        }
    }
}

