package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.FindingReconciliationRun;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.entity.ReportSection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.*;

/** Reconciliation checkpoints co-located with their per-report import batch diagnostics. */
@Repository
public class FindingReconciliationRunRepository {
    private static final Logger log = LoggerFactory.getLogger(FindingReconciliationRunRepository.class);
    private final ImportBatchRepository batches;
    private final ObjectMapper json=JsonMapper.builder().build();

    public FindingReconciliationRunRepository(ImportBatchRepository batches){this.batches=batches;}

    public FindingReconciliationRun save(FindingReconciliationRun run){
        batches.mergeDiagnostics(run.getImportBatch().getId(),Map.of("reconciliationRun",encode(run)));
        return run;
    }
    public FindingReconciliationRun saveAndFlush(FindingReconciliationRun run){return save(run);}

    public Optional<FindingReconciliationRun> findById(UUID id){
        for(ImportBatch batch:batches.findAll()){
            FindingReconciliationRun run=decode(batch);
            if(run!=null&&run.getId().equals(id))return Optional.of(run);
        }
        return Optional.empty();
    }
    public boolean existsByImportBatchId(UUID batchId){return batches.findById(batchId).map(this::decode).map(Objects::nonNull).orElse(false);}
    public boolean existsByReportTypeAndStatus(String type,String status){
        return batches.findAll().stream().filter(batch->type.equals(batch.getReportSection().getId()))
                .map(this::decode).filter(Objects::nonNull).anyMatch(run->status.equals(run.getStatus()));
    }
    public Optional<FindingReconciliationRun> findFirstByImportBatchIdOrderByStartedAtDesc(UUID batchId){
        return batches.findById(batchId).map(this::decode);
    }
    public List<FindingReconciliationRun> findByReportTypeOrderByStartedAtDesc(String type){
        return batches.findAll().stream().filter(batch->type.equals(batch.getReportSection().getId()))
                .map(this::decode).filter(Objects::nonNull)
                .sorted(Comparator.comparing(FindingReconciliationRun::getStartedAt).reversed()).toList();
    }

    private Map<String,Object> encode(FindingReconciliationRun r){
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("id",r.getId().toString());m.put("status",r.getStatus());m.put("actorUserId",r.getActorUserId());
        m.put("correlationId",r.getCorrelationId());m.put("startedAt",r.getStartedAt().toString());
        m.put("completedAt",str(r.getCompletedAt()));m.put("processedRows",r.getProcessedRows());
        m.put("baselineFindings",r.getBaselineFindings());m.put("newFindings",r.getNewFindings());
        m.put("existingOpen",r.getExistingOpen());m.put("unmatchedIdentity",r.getUnmatchedIdentity());
        m.put("existingClosed",r.getExistingClosed());m.put("reopenedFindings",r.getReopenedFindings());
        m.put("returnedUnresolved",r.getReturnedUnresolved());m.put("missingSnapshot",r.getMissingSnapshot());
        m.put("lastSourceRowNumber",r.getLastSourceRowNumber());m.put("reconciliationPhase",r.getReconciliationPhase());
        m.put("lastMissingFindingId",str(r.getLastMissingFindingId()));m.put("diagnosticCode",r.getDiagnosticCode());
        m.put("diagnosticMessage",r.getDiagnosticMessage());return m;
    }

    @SuppressWarnings("unchecked")
    private FindingReconciliationRun decode(ImportBatch batch){
        if(batch==null||batch.getDiagnostics()==null)return null;
        try{
            Map<String,Object> root=json.readValue(batch.getDiagnostics(),json.getTypeFactory().constructMapType(Map.class,String.class,Object.class));
            if(!(root.get("reconciliationRun") instanceof Map<?,?> raw))return null;
            Map<String,Object> m=(Map<String,Object>)raw;
            ReportType type=ReportType.valueOf(batch.getReportSection().getId());
            ReportSection section=new ReportSection(type.name(),type.getDisplayName(),type.getDescription(),type.getReconciliationType(),true);
            FindingReconciliationRun run=new FindingReconciliationRun(UUID.fromString(s(m,"id")),batch,section,s(m,"actorUserId"),s(m,"correlationId"),Instant.parse(s(m,"startedAt")));
            run.restoreState(s(m,"status"),instant(m,"completedAt"),n(m,"processedRows"),n(m,"baselineFindings"),n(m,"newFindings"),
                    n(m,"existingOpen"),n(m,"unmatchedIdentity"),n(m,"existingClosed"),n(m,"reopenedFindings"),n(m,"returnedUnresolved"),
                    n(m,"missingSnapshot"),(int)n(m,"lastSourceRowNumber"),s(m,"reconciliationPhase"),uuid(m,"lastMissingFindingId"),
                    s(m,"diagnosticCode"),s(m,"diagnosticMessage"));
            return run;
        }catch(Exception malformed){
            log.error("operation=finding.reconciliation_checkpoint event=decode_failed status=INVALID batchId={} errorType={}",
                    batch.getId(), malformed.getClass().getSimpleName());
            return null;
        }
    }
    private static String str(Object x){return x==null?null:x.toString();}
    private static String s(Map<String,Object>m,String k){return str(m.get(k));}
    private static long n(Map<String,Object>m,String k){Object x=m.get(k);return x instanceof Number num?num.longValue():0L;}
    private static Instant instant(Map<String,Object>m,String k){String x=s(m,k);return x==null?null:Instant.parse(x);}
    private static UUID uuid(Map<String,Object>m,String k){String x=s(m,k);return x==null?null:UUID.fromString(x);}
}
