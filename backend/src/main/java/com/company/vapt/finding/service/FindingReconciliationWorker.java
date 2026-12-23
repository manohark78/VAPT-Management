package com.company.vapt.finding.service;

import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.enrichment.repository.EnrichmentRunRepository;
import com.company.vapt.enrichment.repository.ReportRecordEnrichmentRepository;
import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.entity.FindingEvent;
import com.company.vapt.finding.entity.FindingSnapshotValues;
import com.company.vapt.finding.entity.FindingReconciliationRun;
import com.company.vapt.finding.repository.FindingEventRepository;
import com.company.vapt.finding.repository.FindingReconciliationRunRepository;
import com.company.vapt.finding.repository.FindingRemediationActionRepository;
import com.company.vapt.finding.repository.ReportFindingRepository;
import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.entity.ReportImportRecord;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.ingestion.repository.ReportImportRecordRepository;
import com.company.vapt.report.repository.ReportSectionRepository;
import com.company.vapt.report.domain.ReportType;

import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.finding.repository.*;
import com.company.vapt.ingestion.repository.*;
import com.company.vapt.report.entity.ReportSection;
import com.company.vapt.enrichment.entity.ReportRecordEnrichment;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.*;

/** Serializes reconciliation per report section and flushes bounded row chunks in one transaction. */
@Service
public class FindingReconciliationWorker {
    private static final Logger log = LoggerFactory.getLogger(FindingReconciliationWorker.class);
    private final FindingReconciliationRunRepository runs;
    private final ImportBatchRepository batches;
    private final ReportSectionRepository sections;
    private final ReportImportRecordRepository reportRecords;
    private final ReportFindingRepository currentFindings;
    private final FindingEventRepository events;
    private final AuditService audit;
    private final PerformanceTimer performanceTimer;
    private final EntityManager entityManager;
    private final EnrichmentRunRepository enrichmentRuns;
    private final ReportRecordEnrichmentRepository enrichments;
    private final FindingRemediationActionRepository remediationActions;
    private final ObjectMapper json = JsonMapper.builder().build();
    private final int chunkSize;

    public FindingReconciliationWorker(FindingReconciliationRunRepository runs, ImportBatchRepository batches,
            ReportSectionRepository sections, ReportImportRecordRepository reportRecords,
            ReportFindingRepository currentFindings, FindingEventRepository events,
            AuditService audit, PerformanceTimer performanceTimer, EntityManager entityManager,
            EnrichmentRunRepository enrichmentRuns, ReportRecordEnrichmentRepository enrichments,
            FindingRemediationActionRepository remediationActions,
            @Value("${vapt.reconciliation.batch-size:250}") int chunkSize) {
        this.runs = runs;
        this.batches = batches;
        this.sections = sections;
        this.reportRecords = reportRecords;
        this.currentFindings = currentFindings;
        this.events = events;
        this.audit = audit;
        this.performanceTimer = performanceTimer;
        this.entityManager = entityManager;
        this.enrichmentRuns = enrichmentRuns;
        this.enrichments = enrichments;
        this.remediationActions = remediationActions;
        this.chunkSize = Math.max(1, Math.min(1000, chunkSize));
    }

    @Transactional
    public ReconciliationResult process(UUID runId, Set<String> duplicateIdentities) {
        FindingReconciliationRun run = runs.findById(runId).orElseThrow();
        UUID batchId = run.getImportBatch().getId();
        String sectionId = run.getReportSection().getId();
        ImportBatch batch = batches.lockById(batchId).orElseThrow();
        if (!"RUNNING".equals(run.getStatus()) || batch.getStatus() != com.company.vapt.ingestion.domain.ImportStatus.RECONCILING) {
            throw new IllegalStateException("Reconciliation run is not ready");
        }
        sections.findById(sectionId).orElseThrow();
        batches.lockReportBatches(sectionId);
        long started = System.nanoTime();
        long processed = 0;
        long baselineRows = 0;
        long newRows = 0;
        long existingRows = 0;
        long unmatchedRows = 0;
        long closedRows = 0, reopenedRows = 0, returnedRows = 0, missingRows = 0;
        int lastRow = run.getLastSourceRowNumber();
        boolean baseline = !batches.existsByReportTypeAndStatus(sectionId,
                com.company.vapt.ingestion.domain.ImportStatus.COMMITTED);
        UUID enrichmentRunId = enrichmentRuns.findFirstByImportBatchIdAndStatusOrderByStartedAtDesc(batchId, "COMPLETED")
                .map(enrichmentRun -> enrichmentRun.getId()).orElse(null);

        if ("SOURCE".equals(run.getReconciliationPhase())) {
            List<ReportImportRecord> sourceChunk = reportRecords
                    .findByImportBatchIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                            batchId, lastRow, PageRequest.of(0, chunkSize));
            if (!sourceChunk.isEmpty()) {
            lastRow = sourceChunk.getLast().getSourceRowNumber();
            Instant observedAt = Instant.now();
            Map<UUID, ReportRecordEnrichment> enrichmentBySource = enrichmentRunId == null ? Map.of()
                    : enrichments.findByEnrichmentRunIdAndSourceRowNumberIn(enrichmentRunId,
                            sourceChunk.stream().map(ReportImportRecord::getSourceRowNumber).toList()).stream()
                        .collect(java.util.stream.Collectors.toMap(e -> e.getSourceRecord().getId(), e -> e, (a, b) -> a));

            Set<String> identities = new HashSet<>();
            sourceChunk.stream().map(ReportImportRecord::getSourceIdentity)
                    .filter(value -> value != null && !value.isBlank()).forEach(identities::add);
            Set<String> validIdentities = new HashSet<>();
            for (String identity : identities) {
                if (!duplicateIdentities.contains(identity)) validIdentities.add(identity);
            }

            Map<String, List<Finding>> candidatesByIdentity = new HashMap<>();
            if (!baseline && !validIdentities.isEmpty()) {
                for (Finding finding : currentFindings.findByIdentityIn(com.company.vapt.report.domain.ReportType.valueOf(sectionId), validIdentities)) {
                    candidatesByIdentity.computeIfAbsent(finding.getSourceUid(), ignored -> new ArrayList<>())
                            .add(finding);
                }
            }
            Map<String, Finding> newByIdentity = new LinkedHashMap<>();
            for (String identity : validIdentities) {
                if (candidatesByIdentity.getOrDefault(identity, List.of()).isEmpty()) {
                    newByIdentity.put(identity, new Finding(UUID.randomUUID(),
                            new ReportSection(sectionId, sectionId, null,
                                    com.company.vapt.report.domain.ReportType.valueOf(sectionId).getReconciliationType(), true), identity, observedAt));
                }
            }
            newByIdentity.forEach((identity, finding) ->
                    candidatesByIdentity.computeIfAbsent(identity, ignored -> new ArrayList<>()).add(finding));

            ImportBatch batchRef = batch;
            Set<UUID> knownFindingIds = candidatesByIdentity.values().stream().flatMap(List::stream)
                    .map(Finding::getId).collect(java.util.stream.Collectors.toSet());
            Set<UUID> priorActionIds = baseline ? Set.of() : remediationActions.findIdsWithExistingAction(
                    com.company.vapt.report.domain.ReportType.valueOf(sectionId), knownFindingIds);
            List<FindingEvent> eventChunk = new ArrayList<>(sourceChunk.size());
            List<ReportFindingRepository.BatchWrite> findingWrites = new ArrayList<>(sourceChunk.size());
            Map<Integer, UUID> findingBySourceRow = new LinkedHashMap<>();
            Map<String,String> rowOutcomes = new LinkedHashMap<>();
            for (ReportImportRecord source : sourceChunk) {
                processed++;
                String identity = source.getSourceIdentity();
                String identityIssue = identityIssue(identity, duplicateIdentities);
                String classification;
                String issue = null;
                Finding selected = null;
                if ("MISSING_UID".equals(identityIssue)) {
                    classification = "UNMATCHED_IDENTITY";
                    issue = "MISSING_UID";
                    rowOutcomes.put(Integer.toString(source.getSourceRowNumber()), issue);
                    unmatchedRows++;
                } else if ("DUPLICATE_UID".equals(identityIssue)) {
                    classification = "UNMATCHED_IDENTITY";
                    issue = "DUPLICATE_UID";
                    rowOutcomes.put(Integer.toString(source.getSourceRowNumber()), issue);
                    unmatchedRows++;
                } else {
                    List<Finding> candidates = candidatesByIdentity.getOrDefault(identity, List.of());
                    if (candidates.size() > 1) {
                        classification = "UNMATCHED_IDENTITY";
                        issue = "DUPLICATE_CANONICAL_IDENTITY";
                        rowOutcomes.put(Integer.toString(source.getSourceRowNumber()), issue);
                        unmatchedRows++;
                    } else {
                        selected = candidates.getFirst();
                        if (newByIdentity.containsKey(identity)) {
                            if (baseline) { classification = "BASELINE"; baselineRows++; }
                            else { classification = "NEW"; newRows++; }
                        }
                        else if ("CLOSED".equals(selected.getLifecycleState())) {
                            classification = "REOPENED"; closedRows++; reopenedRows++;
                            eventChunk.add(new FindingEvent(UUID.randomUUID(), selected, batchRef, source,
                                    "EXISTING_CLOSED", observedAt, run.getActorUserId(), "Previously closed identity reappeared"));
                            selected.reopen(observedAt);
                        } else if (priorActionIds.contains(selected.getId())) {
                            classification = "RETURNED_UNRESOLVED"; returnedRows++;
                        } else { classification = "CARRIED"; existingRows++; }
                    }
                }
                FindingSnapshotValues snapshot = selected == null ? null
                        : snapshot(source, enrichmentBySource.get(source.getId()), selected);
                if (selected != null) findingWrites.add(new ReportFindingRepository.BatchWrite(selected, snapshot, classification, enrichmentRunId));
                if (selected != null && enrichmentBySource.containsKey(source.getId())) {
                    findingBySourceRow.put(source.getSourceRowNumber(), selected.getId());
                }
                if (selected != null) eventChunk.add(new FindingEvent(UUID.randomUUID(), selected, batchRef,
                        source, classification, observedAt, run.getActorUserId(), null));
            }
            com.company.vapt.report.domain.ReportType reportType = com.company.vapt.report.domain.ReportType.valueOf(sectionId);
            if (baseline) currentFindings.insertBaselineBatch(reportType, batchId, findingWrites);
            else currentFindings.applyBatch(reportType, batchId, findingWrites);
            if (enrichmentRunId != null) enrichments.linkFindings(reportType, enrichmentRunId, batchId, findingBySourceRow);
            if (!rowOutcomes.isEmpty()) batches.mergeDiagnostics(batchId, Map.of("rowOutcomes", rowOutcomes));
            events.saveAll(eventChunk);
            entityManager.flush();
            entityManager.clear();
            FindingReconciliationRun progress = runs.findById(runId).orElseThrow();
            progress.recordChunk(lastRow, "SOURCE", processed, baselineRows, newRows, existingRows,
                    unmatchedRows, closedRows, reopenedRows, returnedRows, 0);
            runs.save(progress);
            log.info("operation=finding.persistence event=chunk_completed status=SUCCESS batchId={} runId={} reportType={} findingTable={} presenceTable={} changeTable={} rowsProcessed={} durationMs={} checkpointPhase=SOURCE lastSourceRow={}",
                    batchId, runId, sectionId, sectionId+"_finding", sectionId+"_batch_presence", sectionId+"_finding_change",
                    sourceChunk.size(), elapsedMillis(started), lastRow);
            log.info("operation=finding.reconciliation event=checkpoint status=COMMITTED batchId={} runId={} reportType={} phase=SOURCE lastSourceRow={} chunkRows={} baseline={} added={} carried={} reopened={} unmatched={}",
                    batchId, runId, sectionId, lastRow, processed, baselineRows, newRows, existingRows,
                    reopenedRows, unmatchedRows);
            long processedTotal = progress.getProcessedRows();
            int totalRows = batch.getAcceptedRows();
            long completedChunks = (processedTotal + chunkSize - 1) / chunkSize;
            if (completedChunks % 10 == 0 || processedTotal >= totalRows) {
                long runDurationMs = Math.max(1, java.time.Duration.between(progress.getStartedAt(), Instant.now()).toMillis());
                double percentComplete = totalRows <= 0 ? 100.0
                        : Math.min(100.0, processedTotal * 100.0 / totalRows);
                long rowsPerSecond = processedTotal * 1000L / runDurationMs;
                log.info("operation=finding.reconciliation event=progress status=RUNNING batchId={} runId={} reportType={} phase=SOURCE chunksCompleted={} rowsProcessed={} totalRows={} percentComplete={} rowsPerSecond={} durationMs={} added={} carried={} reopened={} unmatched={}",
                        batchId, runId, sectionId, completedChunks, processedTotal, totalRows,
                        String.format(java.util.Locale.ROOT, "%.1f", percentComplete), rowsPerSecond, runDurationMs,
                        progress.getNewFindings(), progress.getExistingOpen(), progress.getReopenedFindings(),
                        progress.getUnmatchedIdentity());
            }
            return result(progress, false);
            }
            if (batch.isCompleteSnapshot()) {
                run.recordChunk(lastRow, "MISSING", 0, 0, 0, 0, 0, 0, 0, 0, 0);
            } else {
                run.recordChunk(lastRow, "COMPLETE", 0, 0, 0, 0, 0, 0, 0, 0, 0);
            }
            runs.save(run);
        }

        if ("MISSING".equals(run.getReconciliationPhase()) && batch.isCompleteSnapshot()) {
                com.company.vapt.report.domain.ReportType reportType = com.company.vapt.report.domain.ReportType.valueOf(sectionId);
                List<Finding> missing = currentFindings.findOpenMissingFromBatch(reportType, batchId,
                        run.getLastMissingFindingId(), chunkSize);
                if (!missing.isEmpty()) {
                List<FindingEvent> missingEvents = new ArrayList<>(missing.size());
                List<ReportFindingRepository.Presence> missingPresence = new ArrayList<>(missing.size());
                Instant at = Instant.now();
                for (Finding finding : missing) {
                    ImportBatch batchRef = batch;
                    finding.close(run.getActorUserId(),
                            "Absent from the latest report; automatically resolved by report reconciliation.", at);
                    missingPresence.add(new ReportFindingRepository.Presence(finding.getId(), "MISSING_FROM_COMPLETE_SNAPSHOT"));
                    missingEvents.add(new FindingEvent(UUID.randomUUID(), finding, batchRef, null,
                            "MISSING_FROM_COMPLETE_SNAPSHOT", at, run.getActorUserId(),
                            "Identity is absent from the new report and is treated as remediated."));
                    missingEvents.add(new FindingEvent(UUID.randomUUID(), finding, batchRef, null,
                            "CLOSED", at, run.getActorUserId(), "Automatically closed because the identity is absent from the new report."));
                    missingEvents.add(new FindingEvent(UUID.randomUUID(), finding, batchRef, null,
                            "RESOLVED", at, run.getActorUserId(), "Automatically resolved by report reconciliation."));
                }
                currentFindings.updateLifecycleBatch(reportType,missing,batchId);
                currentFindings.recordPresence(reportType, batchId, missingPresence);
                events.saveAll(missingEvents);
                missingRows += missing.size();
                entityManager.flush(); entityManager.clear();
                FindingReconciliationRun progress = runs.findById(runId).orElseThrow();
                progress.advanceMissingCursor(missing.getLast().getId());
                progress.recordChunk(progress.getLastSourceRowNumber(), "MISSING", 0, 0, 0, 0, 0, 0, 0, 0, missingRows);
                runs.save(progress);
                log.info("operation=observation.persistence event=chunk_completed status=SUCCESS batchId={} runId={} reportType={} targetTables={} rowsProcessed={} rowsPersisted={} durationMs={} checkpointPhase=MISSING lastFindingId={}",
                        batchId, runId, sectionId, reportType.name()+"_batch_presence",
                        missing.size(), missing.size(), elapsedMillis(started), missing.getLast().getId());
                log.info("operation=finding.reconciliation event=checkpoint status=COMMITTED batchId={} runId={} reportType={} phase=MISSING lastFindingId={} chunkRows={} missing={}",
                        batchId, runId, sectionId, missing.getLast().getId(), missing.size(), progress.getMissingSnapshot());
                long completedMissingChunks = (progress.getMissingSnapshot() + chunkSize - 1) / chunkSize;
                if (completedMissingChunks % 10 == 0) {
                    long runDurationMs = Math.max(1, java.time.Duration.between(progress.getStartedAt(), Instant.now()).toMillis());
                    log.info("operation=finding.reconciliation event=progress status=RUNNING batchId={} runId={} reportType={} phase=MISSING chunksCompleted={} findingsResolved={} durationMs={} lastFindingId={}",
                            batchId, runId, sectionId, completedMissingChunks, progress.getMissingSnapshot(),
                            runDurationMs, missing.getLast().getId());
                }
                return result(progress, false);
                }
        }

        FindingReconciliationRun completed = runs.findById(runId).orElseThrow();
        completed.completeFromProgress(Instant.now());
        runs.save(completed);
        audit.recordInWorkflowTransaction(completed.getActorUserId(), "ADMIN",
                "FINDING_RECONCILIATION_COMPLETED", "FINDING_RECONCILIATION_RUN", runId.toString(),
                "section=" + sectionId + ";batchId=" + batchId + ";processed=" + completed.getProcessedRows()
                        + ";baseline=" + completed.getBaselineFindings() + ";new=" + completed.getNewFindings() + ";carried=" + completed.getExistingOpen()
                        + ";unmatchedIdentity=" + completed.getUnmatchedIdentity() + ";existingClosed=" + completed.getExistingClosed()
                        + ";reopened=" + completed.getReopenedFindings() + ";returnedUnresolved=" + completed.getReturnedUnresolved()
                        + ";missingFromCompleteSnapshot=" + completed.getMissingSnapshot());
        performanceTimer.recordDuration("finding.reconciliation", "RECONCILING", "SUCCESS",
                java.time.Duration.ofNanos(Math.max(0, System.nanoTime() - started)));
        return result(completed, true);
    }

    static String identityIssue(String identity, Set<String> duplicateIdentities) {
        if (identity == null || identity.isBlank()) return "MISSING_UID";
        return duplicateIdentities.contains(identity) ? "DUPLICATE_UID" : null;
    }

    private long elapsedMillis(long startedNanos) {
        return Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    private ReconciliationResult result(FindingReconciliationRun run, boolean complete) {
        return new ReconciliationResult(run.getProcessedRows(), run.getBaselineFindings(), run.getNewFindings(),
                run.getExistingOpen(), run.getUnmatchedIdentity(), run.getExistingClosed(), run.getReopenedFindings(),
                run.getReturnedUnresolved(), run.getMissingSnapshot(), complete);
    }

    @SuppressWarnings("unchecked")
    private FindingSnapshotValues snapshot(ReportImportRecord source, ReportRecordEnrichment enrichment, Finding finding) {
        try {
            Map<String, String> fields = json.readValue(source.getSourceValues(),
                    json.getTypeFactory().constructMapType(Map.class, String.class, String.class));
            Map<String, Object> enriched = enrichment == null ? Map.of() : json.readValue(enrichment.getEnrichedValuesJson(),
                    json.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
            Map<String, Object> server = enriched.get("server") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
            Map<String, Object> ownerEmailMapping = enriched.get("ownerEmailMapping") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
            Map<String, Object> inventory = enriched.get("applicationInventory") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
            String rating = fields.get("Risk Rating");
            // No approved source date is defined for SLA calculations yet. Persist no fabricated due date.
            Instant dueAt = null;
            String asset = string(enriched.get("asset"));
            boolean appsecReport = ReportType.appsec_findings_pt.name().equals(source.getImportBatch().getReportSection().getId());
            String publicFacing = appsecReport ? fields.get("Public Facing Application")
                    : string(server.get("Public Facing Application"));
            if (publicFacing == null && !appsecReport)
                publicFacing = string(enriched.get("publicFacingApplication"));
            String email = string(ownerEmailMapping.get("Email"));
            String ownedBy = string(server.get("OwnedBy"));
            if (ownedBy == null) ownedBy = fields.get("Primary Owner");

            return new FindingSnapshotValues(source.getSourceValues(), rating, fields.get("Risk Score"),
                    fields.get("Compliance Status"), fields.get("Severity"), fields.get("Type"), fields.get("Port"),
                    fields.get("Results"), fields.get("Targets"), fields.get("Display Name"), fields.get("AppTag"),
                    string(server.get("IP Address")), string(server.get("Tu_AppName")), string(server.get("Environment")),
                    ownedBy, string(server.get("Application ID")), null, dueAt,
                    email, string(ownerEmailMapping.get("CM4")), string(ownerEmailMapping.get("CM5")),
                    string(ownerEmailMapping.get("CM6")), string(inventory.get("Plan Application Owner 1")),
                    string(inventory.get("Plan Application Owner 2")),
                    asset, publicFacing);
        } catch (Exception e) { throw new IllegalStateException("Validated finding snapshot could not be mapped", e); }
    }

    private String string(Object value) { return value == null ? null : value.toString(); }

    public record ReconciliationResult(long processedRows, long baselineFindings, long newFindings, long existingOpen,
            long unmatchedIdentity, long existingClosed, long reopened, long returnedUnresolved,
            long missingFromCompleteSnapshot, boolean complete) { }
}

