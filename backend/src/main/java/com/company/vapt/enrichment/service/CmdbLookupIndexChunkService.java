package com.company.vapt.enrichment.service;

import com.company.vapt.cmdb.entity.CmdbLookupIndexProgress;
import com.company.vapt.cmdb.entity.CmdbLookupIndexState;
import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.entity.CmdbRecordLookup;
import com.company.vapt.cmdb.entity.CmdbVersion;
import com.company.vapt.cmdb.repository.CmdbLookupIndexProgressRepository;
import com.company.vapt.cmdb.repository.CmdbLookupIndexStateRepository;
import com.company.vapt.cmdb.repository.CmdbRecordLookupRepository;
import com.company.vapt.cmdb.repository.CmdbRecordRepository;
import com.company.vapt.cmdb.repository.CmdbVersionRepository;
import com.company.vapt.enrichment.service.CmdbLookupProjection;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Each index checkpoint is a separate, restartable transaction. */
@Service
public class CmdbLookupIndexChunkService {
    private static final int CHUNK_SIZE = 250;
    private final CmdbVersionRepository versions;
    private final CmdbRecordRepository records;
    private final CmdbRecordLookupRepository lookups;
    private final CmdbLookupIndexStateRepository states;
    private final CmdbLookupIndexProgressRepository progress;
    private final CmdbLookupProjection projection;
    private final EntityManager entityManager;

    public CmdbLookupIndexChunkService(CmdbVersionRepository versions, CmdbRecordRepository records,
            CmdbRecordLookupRepository lookups, CmdbLookupIndexStateRepository states,
            CmdbLookupIndexProgressRepository progress, CmdbLookupProjection projection, EntityManager entityManager) {
        this.versions = versions;
        this.records = records;
        this.lookups = lookups;
        this.states = states;
        this.progress = progress;
        this.projection = projection;
        this.entityManager = entityManager;
    }

    @Transactional
    public void initialize(UUID versionId, long recordCount) {
        CmdbVersion version = readyVersion(versionId);
        var state = states.findById(versionId).orElse(null);
        if (state != null && state.getIndexedRecordCount() == recordCount) return;
        if (progress.lockByVersionId(versionId).isPresent()) return;
        lookups.deleteByVersionId(versionId);
        states.deleteById(versionId);
        entityManager.flush();
        progress.saveAndFlush(new CmdbLookupIndexProgress(version.getId()));
    }

    @Transactional
    public boolean processNext(UUID versionId, long expectedCount) {
        CmdbVersion version = readyVersion(versionId);
        CmdbLookupIndexProgress checkpoint = progress.lockByVersionId(versionId).orElse(null);
        if (checkpoint == null) {
            return states.findById(versionId).filter(state -> state.getIndexedRecordCount() == expectedCount).isPresent();
        }
        List<CmdbRecord> chunk = records.findByVersionIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
                versionId, checkpoint.getLastSourceRowNumber(), PageRequest.of(0, CHUNK_SIZE));
        if (!chunk.isEmpty()) {
            List<CmdbRecordLookup> projected = new ArrayList<>(chunk.size() * 3);
            for (CmdbRecord record : chunk) projected.addAll(projection.fromRecord(record, version.getDatasetKey()));
            if (!projected.isEmpty()) lookups.saveAll(projected);
            lookups.flush();
            checkpoint.checkpoint(chunk.getLast().getSourceRowNumber(), chunk.size());
            return false;
        }
        if (checkpoint.getIndexedRecordCount() != expectedCount)
            throw new IllegalStateException("CMDB lookup indexing did not cover the pinned version");
        states.save(new CmdbLookupIndexState(versionId, expectedCount));
        progress.delete(checkpoint);
        return true;
    }

    private CmdbVersion readyVersion(UUID versionId) {
        CmdbVersion version = versions.lockById(versionId)
                .orElseThrow(() -> new IllegalStateException("A pinned CMDB version no longer exists"));
        if (!"READY".equals(version.getStatus())) throw new IllegalStateException("A pinned CMDB version is not ready");
        return version;
    }
}
