package com.company.vapt.finding.service;

import com.company.vapt.finding.entity.Finding;
import com.company.vapt.finding.repository.FindingReconciliationRunRepository;
import com.company.vapt.ingestion.repository.ImportBatchRepository;
import com.company.vapt.report.entity.ReportSection;
import com.company.vapt.report.repository.ReportSectionRepository;

import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.exception.ResourceNotFoundException;
import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.finding.entity.FindingReconciliationRun;
import com.company.vapt.user.repository.AppUserRepository;
import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.entity.ImportBatch;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class FindingReconciliationCoordinator {
    private final ImportBatchRepository batches;
    private final ReportSectionRepository sections;
    private final FindingReconciliationRunRepository runs;
    private final AppUserRepository users;
    private final AuditService audit;
    private final com.company.vapt.finding.repository.ReportPublication publication;

    public FindingReconciliationCoordinator(ImportBatchRepository batches, ReportSectionRepository sections,
            FindingReconciliationRunRepository runs, AppUserRepository users, AuditService audit, com.company.vapt.finding.repository.ReportPublication publication) {
        this.publication = publication;
        this.batches = batches;
        this.sections = sections;
        this.runs = runs;
        this.users = users;
        this.audit = audit;
    }

    // Create the initial cursor transactionally; the worker then commits each chunk
    // independently so later failures can resume from the last completed checkpoint.
    @Transactional
    public FindingReconciliationRun start(UUID batchId, String sectionId, String actor) {
        ImportBatch batch = batches.lockById(batchId)
                .orElseThrow(() -> new ResourceNotFoundException("ImportBatch", batchId.toString()));
        if (!batch.getReportSection().getId().equals(sectionId)) {
            throw new ResourceNotFoundException("ImportBatch", batchId.toString());
        }
        if (batch.getStatus() != ImportStatus.RECONCILING) {
            throw new ValidationException("The report import is not at the reconciliation stage");
        }
        if (runs.existsByImportBatchId(batchId)) {
            throw new ValidationException("This report import already has a reconciliation run");
        }
        var section = sections.findById(sectionId).orElseThrow(() -> new ResourceNotFoundException("ReportSection", sectionId));
        publication.prepare(batch);
        if (runs.existsByReportTypeAndStatus(sectionId, "RUNNING"))
            throw new ValidationException("Another reconciliation is already running for this report section");
        String actorId = users.findByEmail(actor).map(user -> user.getId().toString()).orElse(actor);
        String correlationId = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        if (correlationId == null || correlationId.isBlank()) correlationId = "SYSTEM";

        FindingReconciliationRun run = runs.saveAndFlush(new FindingReconciliationRun(
                UUID.randomUUID(), batch, section, actorId, correlationId, Instant.now()));
        audit.recordInWorkflowTransaction(actorId, "ADMIN", "FINDING_RECONCILIATION_STARTED",
                "FINDING_RECONCILIATION_RUN", run.getId().toString(),
                "section=" + sectionId + ";batchId=" + batchId);
        return run;
    }
}

