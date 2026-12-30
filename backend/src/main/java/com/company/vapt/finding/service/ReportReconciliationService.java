package com.company.vapt.finding.service;

import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.finding.repository.FourSnapshotComparisonRepository;
import com.company.vapt.finding.repository.FourSnapshotComparisonRepository.Counts;
import com.company.vapt.finding.repository.ReconciliationTrendRepository;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.domain.ReportSectionRegistry;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.company.vapt.common.logging.SanitizedLogException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Four-version comparisons use bounded database pages and never build report-wide identity sets in the JVM. */
@Service
public class ReportReconciliationService {
    private static final Logger log = LoggerFactory.getLogger(ReportReconciliationService.class);
    private static final int PAGE_SIZE = 25;
    private static final DateTimeFormatter VERSION_LABEL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);
    private static final Map<String, String> FIELD_LABELS = Map.ofEntries(
            Map.entry("risk_rating", "Risk Rating"), Map.entry("risk_score", "Risk Score"),
            Map.entry("compliance_status", "Compliance Status"), Map.entry("severity", "Severity"),
            Map.entry("finding_type", "Type"), Map.entry("port", "Port"), Map.entry("results", "Results"),
            Map.entry("targets", "Targets"), Map.entry("display_name", "Display Name"),
            Map.entry("app_tag", "AppTag"), Map.entry("ip_address", "IP Address"),
            Map.entry("application_name", "Application Name"), Map.entry("environment", "Environment"),
            Map.entry("owned_by", "Owner"), Map.entry("application_id", "Application ID"),
            Map.entry("remediation_date", "Remediation Date"), Map.entry("sla_due_at", "SLA Due At"),
            Map.entry("owner_email", "Owner Email"), Map.entry("cm4", "CM4"),
            Map.entry("cm5", "CM5"), Map.entry("cm6", "CM6"),
            Map.entry("plan_application_owner_1", "Plan Application Owner 1"),
            Map.entry("plan_application_owner_2", "Plan Application Owner 2"),
            Map.entry("asset", "Asset"), Map.entry("public_facing_application", "Public Facing Application"),
            Map.entry("enrichment_run_id", "CMDB Enrichment Run"));

    private final ImportBatchService batches;
    private final FindingWorkspaceService workspace;
    private final ReportSectionRegistry sections;
    private final FourSnapshotComparisonRepository comparisons;
    private final ReconciliationTrendRepository trends;
    private final ObjectMapper json = JsonMapper.builder().build();

    public ReportReconciliationService(ImportBatchService batches, FindingWorkspaceService workspace,
            ReportSectionRegistry sections, FourSnapshotComparisonRepository comparisons,
            ReconciliationTrendRepository trends) {
        this.batches = batches;
        this.workspace = workspace;
        this.sections = sections;
        this.comparisons = comparisons;
        this.trends = trends;
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Reconciliation reconcile(String sectionKey, List<UUID> selectedIds, Authentication auth, int page, int requestedSize) {
        java.time.Instant startedAt = java.time.Instant.now();
        long startedNanos = System.nanoTime();
        ReportType section = sections.resolve(sectionKey);
        FindingWorkspaceService.UserContext user = workspace.context(auth);
        List<ImportBatch> committed = batches.getCommittedVersions(section).stream()
                .filter(batch -> batch.getCompletedAt() != null).toList();
        List<Version> versions = committed.stream().map(batch -> {
            java.time.LocalDate date = batch.getReportDate() != null ? batch.getReportDate()
                    : batch.getCompletedAt().atZone(ZoneOffset.UTC).toLocalDate();
            return new Version(batch.getId(), batch.getCreatedAt(), batch.getCompletedAt(),
                    date + " · " + VERSION_LABEL.format(batch.getCompletedAt()), batch.isCompleteSnapshot());
        }).toList();
        List<ImportBatch> trendBatches = selectedIds == null || selectedIds.isEmpty()
                ? committed.stream().skip(Math.max(0, committed.size() - 8L)).toList()
                : committed.stream().filter(batch -> selectedIds.contains(batch.getId())).toList();
        Map<UUID, ReconciliationTrendRepository.TrendCounts> trendCounts = trends.findByBatches(section, trendBatches.stream()
                .map(ImportBatch::getId).toList(), user.admin(), user.userId());
        List<TrendPoint> trend = trendBatches.stream()
                .map(batch -> {
                    java.time.LocalDate reportDate = batch.getReportDate() != null ? batch.getReportDate()
                            : batch.getCompletedAt().atZone(ZoneOffset.UTC).toLocalDate();
                    var counts = trendCounts.getOrDefault(batch.getId(), ReconciliationTrendRepository.TrendCounts.ZERO);
                    return new TrendPoint(batch.getId(), reportDate.toString(), batch.getCompletedAt(),
                            counts.openFindings(), counts.closedFindings(), counts.newFindings(),
                            counts.reopenedFindings(), counts.carriedForwardFindings());
                }).toList();
        if (selectedIds == null || selectedIds.isEmpty())
            return new Reconciliation(versions, trend, null, List.of(), 0, 0, 0, 4);
        if (selectedIds.size() != 4) {
            if (new HashSet<>(selectedIds).size() != selectedIds.size())
                throw new ValidationException("Select distinct committed snapshots from this report type");
            int previous = -1;
            for (UUID id : selectedIds) {
                int index = indexOf(committed, id);
                if (index <= previous) throw new ValidationException("Select committed snapshots in chronological order");
                if (!committed.get(index).isCompleteSnapshot())
                    throw new ValidationException("Comparison requires complete reports; partial uploads are grouped with their completed report");
                previous = index;
            }
            Set<UUID> selected = new HashSet<>(selectedIds);
            List<TrendPoint> selectedTrend = trend.stream().filter(point -> selected.contains(point.id())).toList();
            return new Reconciliation(versions, selectedTrend, null, List.of(), 0, 0, 0, selectedIds.size());
        }
        if (selectedIds.size() != 4 || new HashSet<>(selectedIds).size() != 4)
            throw new ValidationException("Select four distinct committed snapshots from this report type");

        List<UUID> ordered = new ArrayList<>(selectedIds);
        int prior = -1;
        List<ImportBatch> selected = new ArrayList<>(4);
        for (UUID id : ordered) {
            int index = indexOf(committed, id);
            if (index <= prior) throw new ValidationException("Select four committed snapshots in chronological order");
            prior = index;
            selected.add(committed.get(index));
        }
        if (selected.stream().anyMatch(batch -> !batch.isCompleteSnapshot()))
            throw new ValidationException("Four-snapshot comparison requires full reports; partial uploads must be grouped before comparison");
        boolean complete = selected.get(3).isCompleteSnapshot();
        int size = Math.max(1, Math.min(100, requestedSize <= 0 ? PAGE_SIZE : requestedSize));
        int pageNumber = Math.max(0, page);
        Counts counts;
        long total;
        int totalPages;
        List<ComparisonEntry> entries;
        try {
            counts = comparisons.counts(section.name(), ordered, user.admin(), user.userId(), complete);
            total = comparisons.countIdentities(section.name(), ordered, user.admin(), user.userId());
            totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / size);
            if (totalPages > 0) pageNumber = Math.min(pageNumber, totalPages - 1);
            else pageNumber = 0;
            long offset = (long) pageNumber * size;
            entries = comparisons.page(section.name(), ordered, user.admin(), user.userId(),
                    Math.toIntExact(offset), size).stream().map(this::entry).toList();
        } catch (RuntimeException failure) {
            log.error("operation=snapshot.comparison event=completed status=FAILED reportType={} scope={} actorId={} snapshotIds={} startedAt={} completedAt={} durationMs={} errorType={}",
                    section.name(), user.admin() ? "ADMIN_ALL" : "USER_SCOPED", user.userId(), List.copyOf(ordered),
                    startedAt, java.time.Instant.now(), Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L),
                    failure.getClass().getSimpleName(), SanitizedLogException.from(failure));
            throw failure;
        }
        CountsDto dto = new CountsDto(counts.newFindings(), counts.carriedFindings(),
                complete ? counts.resolvedFindings() : null, complete ? counts.pendingReview() : null,
                counts.returnedFindings(), counts.reopenedFindings(),
                "appsec_findings_pt".equals(section.name()) ? "Record Id" : "UID");
        java.util.List<UUID> selectedSnapshotIds = List.copyOf(ordered);
        log.info("operation=snapshot.comparison event=completed status=SUCCESS reportType={} scope={} actorId={} snapshotIds={} completeSnapshot={} page={} pageSize={} totalIdentities={} pageRows={} added={} carried={} resolved={} pendingReview={} returned={} reopened={} startedAt={} completedAt={} durationMs={}",
                section.name(), user.admin() ? "ADMIN_ALL" : "USER_SCOPED", user.userId(), selectedSnapshotIds,
                complete, pageNumber, size, total, entries.size(), counts.newFindings(), counts.carriedFindings(),
                complete ? counts.resolvedFindings() : 0, complete ? counts.pendingReview() : 0,
                counts.returnedFindings(), counts.reopenedFindings(), startedAt, java.time.Instant.now(),
                Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L));
        return new Reconciliation(versions, trend, dto, entries, total, pageNumber, totalPages, 4);
    }

    @SuppressWarnings("unchecked")
    private ComparisonEntry entry(Object[] row) {
        String identity = Objects.toString(row[0], "");
        List<Boolean> presence = new ArrayList<>(4);
        List<String> classifications = new ArrayList<>(4);
        List<Map<String, String>> valuesBySnapshot = new ArrayList<>(4);
        int offset = 1;
        for (int snapshot = 0; snapshot < 4; snapshot++) {
            presence.add(Boolean.TRUE.equals(row[offset++]));
            classifications.add((String) row[offset++]);
            String raw = (String) row[offset++];
            Map<String, String> values = new LinkedHashMap<>();
            if (raw != null) {
                try { values.putAll(json.readValue(raw, json.getTypeFactory().constructMapType(Map.class, String.class, String.class))); }
                catch (Exception ignored) { values.put("Source Values", raw); }
            }
            for (String column : FourSnapshotComparisonRepository.valueColumns().subList(1,
                    FourSnapshotComparisonRepository.valueColumns().size())) {
                Object value = row[offset++];
                if (value != null) values.put(FIELD_LABELS.getOrDefault(column, column), value.toString());
            }
            valuesBySnapshot.add(values);
        }
        Set<String> names = new TreeSet<>();
        valuesBySnapshot.forEach(values -> names.addAll(values.keySet()));
        Map<String, List<String>> history = new LinkedHashMap<>();
        List<String> changed = new ArrayList<>();
        for (String field : names) {
            List<String> values = valuesBySnapshot.stream().map(snapshot -> snapshot.get(field)).toList();
            if (values.stream().filter(Objects::nonNull).distinct().count() > 1) changed.add(field);
            if (values.stream().anyMatch(Objects::nonNull)) history.put(field, values);
        }
        return new ComparisonEntry(identity, presence, classifications, changed, history);
    }

    private int indexOf(List<ImportBatch> candidates, UUID id) {
        for (int i = 0; i < candidates.size(); i++) if (candidates.get(i).getId().equals(id)) return i;
        return -1;
    }

    public record Version(UUID id, java.time.Instant createdAt, java.time.Instant completedAt, String label, boolean completeSnapshot) { }
    public record TrendPoint(UUID id, String label, java.time.Instant completedAt, long openFindings,
            long closedFindings, long newFindings, long reopenedFindings, long carriedForwardFindings) { }
    public record CountsDto(long newFindings, long carriedFindings, Long resolvedFindings, Long pendingReview,
            long returnedFindings, long reopenedFindings, String identityField) { }
    public record ComparisonEntry(String identity, List<Boolean> present, List<String> classifications,
            List<String> changedFields, Map<String, List<String>> fieldHistory) { }
    public record Reconciliation(List<Version> versions, List<TrendPoint> trend, CountsDto comparison,
            List<ComparisonEntry> entries, long totalIdentities, int page, int totalPages, int requiredSnapshots) { }
}

