package com.company.vapt.cmdb.service;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Writes bounded chunks into the reportable typed CMDB inventory tables. */
@Service
public class CmdbRecordPersistenceService {
    private final CmdbRecordRepository repository;
    private final com.company.vapt.cmdb.repository.CmdbVersionRepository versions;
    public CmdbRecordPersistenceService(CmdbRecordRepository repository, com.company.vapt.cmdb.repository.CmdbVersionRepository versions) {
        this.repository=repository; this.versions=versions;
    }

    @Transactional
    public void saveChunk(UUID versionId, List<CmdbRecord> rows) {
        var version = versions.lockById(versionId).orElseThrow();
        if (!"PROCESSING".equals(version.getStatus()))
            throw new IllegalStateException("CMDB processing stopped");
        repository.saveChunk(versionId, rows);
        version.recordChunk(rows.size());
    }

    @Transactional
    public void deleteRows(UUID versionId) { repository.deleteVersionRows(versionId); }
}
