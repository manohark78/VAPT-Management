package com.company.vapt.enrichment.service;

import com.company.vapt.cmdb.repository.CmdbRecordLookupRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Prepares a bounded in-process search cache over immutable inventory rows. */
@Service
public class CmdbLookupIndexService {
    private final CmdbRecordLookupRepository lookupRepository;
    public CmdbLookupIndexService(CmdbRecordLookupRepository lookupRepository) { this.lookupRepository = lookupRepository; }
    @Transactional
    public void ensureIndexed(UUID versionId) { lookupRepository.indexVersion(versionId); }

    @Transactional
    public void evict(UUID versionId) { lookupRepository.evict(versionId); }
}
