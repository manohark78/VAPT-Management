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
    public CmdbRecordPersistenceService(CmdbRecordRepository repository) { this.repository = repository; }

    @Transactional
    public void saveChunk(UUID versionId, List<CmdbRecord> rows) { repository.saveChunk(versionId, rows); }

    @Transactional
    public void deleteRows(UUID versionId) { repository.deleteVersionRows(versionId); }
}
