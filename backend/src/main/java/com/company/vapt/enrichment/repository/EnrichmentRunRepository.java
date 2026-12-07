package com.company.vapt.enrichment.repository;

import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Enrichment run summaries are retained in the owning report batch diagnostics JSON. */
@Repository
public class EnrichmentRunRepository {
    private static final String RUNS_KEY = "enrichmentRuns";
    private final ImportBatchRepository batches;
    private final ObjectMapper json = JsonMapper.builder().build();

    public EnrichmentRunRepository(ImportBatchRepository batches) { this.batches = batches; }

    public EnrichmentRun save(EnrichmentRun run) {
        ImportBatch batch = run.getImportBatch();
        Map<String, Object> diagnostics = diagnostics(batch.getDiagnostics());
        List<Map<String, Object>> runData = runData(diagnostics);
        Map<String, Object> encoded = encode(run);
        boolean replaced = false;
        for (int i = 0; i < runData.size(); i++) {
            if (run.getId().toString().equals(text(runData.get(i).get("id")))) {
                runData.set(i, encoded); replaced = true; break;
            }
        }
        if (!replaced) runData.add(encoded);
        diagnostics.put(RUNS_KEY, runData);
        try { batch.setDiagnostics(json.writeValueAsString(diagnostics)); }
        catch (Exception failure) { throw new IllegalStateException("Could not serialize enrichment run diagnostics", failure); }
        batches.save(batch);
        return run;
    }

    public EnrichmentRun saveAndFlush(EnrichmentRun run) { return save(run); }

    public Optional<EnrichmentRun> findById(UUID runId) {
        if (runId == null) return Optional.empty();
        for (ImportBatch batch : batches.findAll()) {
            Optional<EnrichmentRun> found = findForBatch(batch, runId);
            if (found.isPresent()) return found;
        }
        return Optional.empty();
    }

    public boolean existsById(UUID runId) { return findById(runId).isPresent(); }

    public boolean existsByImportBatchIdAndStatus(UUID batchId, String status) {
        ImportBatch batch = batches.findById(batchId).orElse(null);
        return batch != null && readRuns(batch).stream().anyMatch(run -> status.equals(run.getStatus()));
    }

    public Optional<EnrichmentRun> findFirstByImportBatchIdAndStatusOrderByStartedAtDesc(UUID batchId, String status) {
        return findByImportBatchIdOrderByStartedAtDesc(batchId, Pageable.unpaged()).getContent().stream()
                .filter(run -> status.equals(run.getStatus())).findFirst();
    }

    public Page<EnrichmentRun> findByImportBatchIdOrderByStartedAtDesc(UUID batchId, Pageable page) {
        ImportBatch batch = batches.findById(batchId).orElse(null);
        if (batch == null) return new PageImpl<>(List.of(), page, 0);
        List<EnrichmentRun> all = readRuns(batch).stream()
                .sorted(Comparator.comparing(EnrichmentRun::getStartedAt).reversed()).toList();
        if (page.isUnpaged()) return new PageImpl<>(all);
        int start = Math.toIntExact(Math.min(page.getOffset(), all.size()));
        int end = Math.min(all.size(), start + page.getPageSize());
        return new PageImpl<>(all.subList(start, end), page, all.size());
    }

    private Optional<EnrichmentRun> findForBatch(ImportBatch batch, UUID id) {
        return readRuns(batch).stream().filter(run -> run.getId().equals(id)).findFirst();
    }

    private List<EnrichmentRun> readRuns(ImportBatch batch) {
        return runData(diagnostics(batch.getDiagnostics())).stream().map(data -> decode(batch, data)).toList();
    }

    private EnrichmentRun decode(ImportBatch batch, Map<String, Object> d) {
        return EnrichmentRun.restore(uuid(d, "id"), batch, uuid(d,"serverVersionId"), uuid(d,"networkVersionId"),
                uuid(d,"gcpVersionId"), uuid(d,"ownerEmailMappingVersionId"), uuid(d,"applicationInventoryVersionId"),
                text(d.get("status")), text(d.get("mappingMethod")), text(d.get("actorUserId")), text(d.get("correlationId")),
                instant(d.get("startedAt")), instant(d.get("completedAt")), number(d,"processedRows"), number(d,"matchedRows"),
                number(d,"unmatchedRows"), number(d,"ambiguousRows"), text(d.get("diagnosticCode")), text(d.get("diagnosticMessage")));
    }

    private Map<String, Object> encode(EnrichmentRun run) {
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("id",run.getId().toString()); out.put("status",run.getStatus()); out.put("mappingMethod",run.getMappingMethod());
        out.put("actorUserId",run.getActorUserId()); out.put("correlationId",run.getCorrelationId());
        put(out,"serverVersionId",run.getServerVersionId()); put(out,"networkVersionId",run.getNetworkVersionId());
        put(out,"gcpVersionId",run.getGcpVersionId()); put(out,"ownerEmailMappingVersionId",run.getOwnerEmailMappingVersionId());
        put(out,"applicationInventoryVersionId",run.getApplicationInventoryVersionId());
        out.put("startedAt",run.getStartedAt().toString()); out.put("completedAt",run.getCompletedAt()==null?null:run.getCompletedAt().toString());
        out.put("processedRows",run.getProcessedRows()); out.put("matchedRows",run.getMatchedRows());
        out.put("unmatchedRows",run.getUnmatchedRows()); out.put("ambiguousRows",run.getAmbiguousRows());
        out.put("diagnosticCode",run.getDiagnosticCode()); out.put("diagnosticMessage",run.getDiagnosticMessage());
        return out;
    }

    private Map<String,Object> diagnostics(String raw) {
        if (raw == null || raw.isBlank()) return new LinkedHashMap<>();
        try { return new LinkedHashMap<>(json.readValue(raw, Map.class)); }
        catch (Exception malformed) { throw new IllegalStateException("Import batch diagnostics are not valid JSON", malformed); }
    }
    @SuppressWarnings("unchecked") private List<Map<String,Object>> runData(Map<String,Object> d) {
        Object value=d.get(RUNS_KEY); if (!(value instanceof List<?> list)) return new ArrayList<>();
        return new ArrayList<>((List<Map<String,Object>>) list);
    }
    private static void put(Map<String,Object> d,String key,UUID value){d.put(key,value==null?null:value.toString());}
    private static UUID uuid(Map<String,Object>d,String key){String v=text(d.get(key));return v==null?null:UUID.fromString(v);}
    private static long number(Map<String,Object>d,String key){Object v=d.get(key);return v instanceof Number n?n.longValue():0L;}
    private static String text(Object value){return value==null?null:String.valueOf(value);}
    private static Instant instant(Object value){String v=text(value);return v==null?null:Instant.parse(v);}
}
