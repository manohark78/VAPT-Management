package com.company.vapt.cmdb.service;

import com.company.vapt.audit.service.AuditService;
import com.company.vapt.cmdb.entity.CmdbVersion;
import com.company.vapt.cmdb.repository.CmdbVersionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Commits batch state and serializes per-dataset active-version changes. */
@Service
public class CmdbVersionTransactionService {
    private final CmdbVersionRepository versions;
    private final AuditService audit;
    private final CmdbRefreshQueue queue;

    public CmdbVersionTransactionService(CmdbVersionRepository versions, AuditService audit, CmdbRefreshQueue queue) {
        this.queue=queue;
        this.versions = versions;
        this.audit = audit;
    }

    @Transactional
    public void markProcessing(UUID id, String actor) {
        CmdbVersion version = versions.lockById(id).orElseThrow();
        version.markProcessing();
        versions.save(version);
        audit.recordInWorkflowTransaction(actor, "ADMIN", "CMDB_IMPORT_PROCESSING_STARTED", "CMDB_VERSION",
                id.toString(), "dataset=" + version.getDatasetKey());
    }

    @Transactional
    public CmdbVersion completeAndActivate(UUID id, int sheet, String sheetName, int header,
                                           String mapping, String profile, long total, long processed,
                                           String actor) {
        queue.lock();
        CmdbVersion version = versions.lockById(id).orElseThrow();
        if (!"PROCESSING".equals(version.getStatus())) throw new IllegalStateException("Upload no longer processing");
        version.complete(sheet, sheetName, header, mapping, profile, total, processed);
        version.setCounts(total, processed, 0);
        activateLocked(version,actor);
        versions.save(version);
        audit.recordInWorkflowTransaction(actor, "ADMIN", "CMDB_VERSION_ACTIVATED", "CMDB_VERSION",
                id.toString(), "dataset=" + version.getDatasetKey());
        return version;
    }

    @Transactional
    public CmdbVersion activate(UUID id, String actor) {
        queue.lock();
        CmdbVersion target = versions.lockById(id).orElseThrow();
        if (!"READY".equals(target.getStatus()))
            throw new IllegalStateException("Only ready versions can be activated");
        activateLocked(target,actor);
        versions.save(target);
        audit.recordInWorkflowTransaction(actor, "ADMIN", "CMDB_VERSION_ACTIVATED", "CMDB_VERSION",
                id.toString(), "dataset=" + target.getDatasetKey());
        return target;
    }

    private void activateLocked(CmdbVersion target,String actor) {
        // The target row always exists, so this ordered lock set serializes concurrent
        // activations even when the dataset has no prior ACTIVE batch.
        for (CmdbVersion version : versions.lockByDatasetKey(target.getDatasetKey())) {
            if (version.isActive() && !version.getId().equals(target.getId())) {
                queue.enqueue(target.getDatasetKey(),version.getId(),target.getId(),actor);
                version.deactivate();
                versions.save(version);
            }
        }
        target.activate();
    }

    @Transactional
    public CmdbVersion fail(UUID id, String diagnostics, long total, long processed, long rejected, String actor) {
        CmdbVersion version = versions.lockById(id).orElseThrow();
        if ("CANCELLED".equals(version.getStatus())) return version;
        if ("READY".equals(version.getStatus())) throw new IllegalStateException("Version already published");
        version.fail(diagnostics);
        version.setCounts(total, processed, rejected);
        versions.save(version);
        audit.recordInWorkflowTransaction(actor, "ADMIN", "CMDB_IMPORT_FAILED", "CMDB_VERSION",
                id.toString(), "dataset=" + version.getDatasetKey() + "; rejectedRows=" + rejected);
        return version;
    }
}
