package com.company.vapt.enrichment.service;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.entity.CmdbRecordLookup;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class CmdbLookupProjection {
    private static final int MAX_LOOKUP_VALUE_LENGTH = 4096;
    private static final java.util.Set<String> INVENTORY_DATASETS = java.util.Set.of("SERVER", "NETWORK", "GCP");

    private final ObjectMapper json = JsonMapper.builder().build();
    private final CmdbLookupNormalizer normalizer;

    public CmdbLookupProjection(CmdbLookupNormalizer normalizer) { this.normalizer = normalizer; }

    @SuppressWarnings("unchecked")
    public List<CmdbRecordLookup> fromRecord(CmdbRecord record, String datasetKey) {
        try {
            Map<String, Object> payload = json.readValue(record.getValuesJson(),
                    json.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
            Object fieldObject = payload.get("fields");
            if (!(fieldObject instanceof Map<?, ?> fields)) return List.of();
            List<CmdbRecordLookup> rows = new ArrayList<>();
            java.util.Set<String> seenKeys = new java.util.HashSet<>();

            if (INVENTORY_DATASETS.contains(datasetKey)) {
                // Host / Hostname
                Object hostObj = fields.get("Hostname") != null ? fields.get("Hostname") : fields.get("Host");
                if (hostObj == null && payload.get("source") instanceof Map<?, ?> source) {
                    hostObj = source.get("Hostname") != null ? source.get("Hostname") : source.get("Host");
                }
                String host = hostObj == null ? null : hostObj.toString();
                String normHost = normalizer.normalize("Hostname", host);
                if (normHost != null && normHost.length() <= MAX_LOOKUP_VALUE_LENGTH) {
                    addUniqueLookup(rows, seenKeys, new CmdbRecordLookup(record.getVersionId(), record.getId(),
                            record.getSourceRowNumber(), "Hostname", normalizer.hash(normHost), normHost));
                    if (normHost.contains(".")) {
                        String firstLabel = normHost.split("\\.", -1)[0];
                        if (!firstLabel.isBlank()) {
                            addUniqueLookup(rows, seenKeys, new CmdbRecordLookup(record.getVersionId(), record.getId(),
                                    record.getSourceRowNumber(), "HostShortLabel", normalizer.hash(firstLabel), firstLabel));
                        }
                    }
                }

                // Name / FQDN
                Object fqdnObj = fields.get("Name") != null ? fields.get("Name") : fields.get("FQDN");
                if (fqdnObj == null && payload.get("source") instanceof Map<?, ?> source) {
                    fqdnObj = source.get("Name") != null ? source.get("Name")
                            : (source.get("Network DNS Record") != null ? source.get("Network DNS Record") : source.get("FQDN"));
                }
                String fqdn = fqdnObj == null ? null : fqdnObj.toString();
                String normFqdn = normalizer.normalize("FQDN", fqdn);
                if (normFqdn != null && normFqdn.length() <= MAX_LOOKUP_VALUE_LENGTH) {
                    addUniqueLookup(rows, seenKeys, new CmdbRecordLookup(record.getVersionId(), record.getId(),
                            record.getSourceRowNumber(), "FQDN", normalizer.hash(normFqdn), normFqdn));
                    if (normFqdn.contains(".")) {
                        String firstLabel = normFqdn.split("\\.", -1)[0];
                        if (!firstLabel.isBlank()) {
                            addUniqueLookup(rows, seenKeys, new CmdbRecordLookup(record.getVersionId(), record.getId(),
                                    record.getSourceRowNumber(), "HostShortLabel", normalizer.hash(firstLabel), firstLabel));
                        }
                    }
                }

                addLookup(record, fields, "IP Address", "IP Address", rows, seenKeys);
                addLookup(record, fields, "OwnedBy", "OwnedBy", rows, seenKeys);
                addLookup(record, fields, "Application ID", "Application ID", rows, seenKeys);
            } else if ("OWNER_EMAIL_MAPPING".equals(datasetKey)) {
                addLookup(record, fields, "Preferred Name", "Preferred Name", rows, seenKeys);
            } else if ("APPLICATION_INVENTORY".equals(datasetKey)) {
                addLookup(record, fields, "ApplicationId", "ApplicationId", rows, seenKeys);
            }

            return rows;
        } catch (Exception e) {
            throw new IllegalStateException("Could not project a validated CMDB record", e);
        }
    }

    private void addLookup(CmdbRecord record, Map<?, ?> fields, String fieldKey, String indexKey,
                           List<CmdbRecordLookup> rows, java.util.Set<String> seenKeys) {
        Object raw = fields.get(fieldKey);
        String value = raw == null ? null : raw.toString();
        String normalized = normalizer.normalize(indexKey, value);
        if (normalized != null && normalized.length() <= MAX_LOOKUP_VALUE_LENGTH) {
            addUniqueLookup(rows, seenKeys, new CmdbRecordLookup(record.getVersionId(), record.getId(),
                    record.getSourceRowNumber(), indexKey, normalizer.hash(normalized), normalized));
        }
    }

    private void addUniqueLookup(List<CmdbRecordLookup> rows, java.util.Set<String> seenKeys, CmdbRecordLookup row) {
        if (seenKeys.add(row.getFieldName() + ":" + row.getValueHash())) {
            rows.add(row);
        }
    }
}

