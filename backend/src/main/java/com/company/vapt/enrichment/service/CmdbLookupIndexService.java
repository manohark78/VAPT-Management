package com.company.vapt.enrichment.service;

import com.company.vapt.cmdb.entity.CmdbLookupIndexState;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.cmdb.repository.CmdbLookupIndexStateRepository;
import org.springframework.stereotype.Service;
import java.util.UUID;

/** Builds the lookup projection for pre-V6 immutable CMDB versions without loading a full dataset. */
@Service
public class CmdbLookupIndexService {
    private final CmdbRecordRepository records;
    private final CmdbLookupIndexStateRepository states;
    private final CmdbLookupIndexChunkService chunks;

    public CmdbLookupIndexService(CmdbRecordRepository records, CmdbLookupIndexStateRepository states,
                                  CmdbLookupIndexChunkService chunks) {
        this.records = records; this.states = states; this.chunks = chunks;
    }

    public void ensureIndexed(UUID versionId) {
        long recordCount = records.countVersionRows(versionId);
        CmdbLookupIndexState state = states.findById(versionId).orElse(null);
        if (state != null && state.getIndexedRecordCount() == recordCount) return;
        chunks.initialize(versionId, recordCount);
        while (!chunks.processNext(versionId, recordCount)) { /* each call commits a bounded chunk */ }
    }
}
