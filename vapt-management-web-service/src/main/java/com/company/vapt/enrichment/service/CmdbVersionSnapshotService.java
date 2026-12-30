package com.company.vapt.enrichment.service;

import com.company.vapt.cmdb.repository.CmdbVersionRepository;

import com.company.vapt.cmdb.entity.CmdbVersion;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Locks dataset pointers in a stable order so all three active versions form one snapshot. */
@Service
public class CmdbVersionSnapshotService {
    private static final List<String> DATASETS = List.of("APPLICATION_INVENTORY", "OWNER_EMAIL_MAPPING", "SERVER", "NETWORK", "GCP");
    private final CmdbVersionRepository versions;

    public CmdbVersionSnapshotService(CmdbVersionRepository versions) {
        this.versions = versions;
    }

    @Transactional
    public CmdbVersionSnapshot capture() {
        List<String> missing = new ArrayList<>();
        Map<String, UUID> ids = new LinkedHashMap<>();
        for (String key : DATASETS) {
            // Lock dataset rows in a stable order. Activation uses the same lock set,
            // so one enrichment run cannot pin a mixed version snapshot.
            CmdbVersion version = versions.lockByDatasetKey(key).stream()
                    .filter(candidate -> candidate.isActive() && "READY".equals(candidate.getStatus()))
                    .max(java.util.Comparator.comparing(CmdbVersion::getCreatedAt)).orElse(null);
            if (version == null || !"READY".equals(version.getStatus())) {
                missing.add(key);
                continue;
            }
            ids.put(key, version.getId());
        }
        return new CmdbVersionSnapshot(ids.get("SERVER"), ids.get("NETWORK"), ids.get("GCP"),
                ids.get("OWNER_EMAIL_MAPPING"), ids.get("APPLICATION_INVENTORY"), List.copyOf(missing));
    }
}

