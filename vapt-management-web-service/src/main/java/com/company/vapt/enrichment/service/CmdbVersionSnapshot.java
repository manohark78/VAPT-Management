package com.company.vapt.enrichment.service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public record CmdbVersionSnapshot(
        UUID serverVersionId,
        UUID networkVersionId,
        UUID gcpVersionId,
        UUID ownerEmailMappingVersionId,
        UUID applicationInventoryVersionId,
        List<String> missingDatasets
) {
    public CmdbVersionSnapshot(UUID serverVersionId, UUID ownerEmailMappingVersionId,
                               UUID applicationInventoryVersionId, List<String> missingDatasets) {
        this(serverVersionId, null, null, ownerEmailMappingVersionId, applicationInventoryVersionId, missingDatasets);
    }

    public boolean complete() { return missingDatasets.isEmpty(); }

    public boolean completeFor(String reportSectionId) {
        return missingFor(reportSectionId).isEmpty();
    }

    public List<String> missingFor(String reportSectionId) {
        if ("appsec_findings_pt".equals(reportSectionId)) {
            return missingDatasets.contains("OWNER_EMAIL_MAPPING") ? List.of("OWNER_EMAIL_MAPPING") : List.of();
        }
        if ("internal_va".equals(reportSectionId)) {
            List<String> required = new ArrayList<>();
            if (missingDatasets.contains("OWNER_EMAIL_MAPPING")) required.add("OWNER_EMAIL_MAPPING");
            if (missingDatasets.contains("APPLICATION_INVENTORY")) required.add("APPLICATION_INVENTORY");
            if (missingDatasets.contains("SERVER")) required.add("SERVER");
            if (missingDatasets.contains("NETWORK")) required.add("NETWORK");
            if (missingDatasets.contains("GCP")) required.add("GCP");
            return required;
        }
        if ("verizon_network_pt".equals(reportSectionId)) {
            List<String> required = new ArrayList<>();
            if (missingDatasets.contains("OWNER_EMAIL_MAPPING")) required.add("OWNER_EMAIL_MAPPING");
            if (missingDatasets.contains("APPLICATION_INVENTORY")) required.add("APPLICATION_INVENTORY");
            if (missingDatasets.contains("NETWORK")) required.add("NETWORK");
            return required;
        }
        List<String> required = new ArrayList<>();
        if (missingDatasets.contains("OWNER_EMAIL_MAPPING")) required.add("OWNER_EMAIL_MAPPING");
        if (missingDatasets.contains("APPLICATION_INVENTORY")) required.add("APPLICATION_INVENTORY");
        if (missingDatasets.contains("GCP")) required.add("GCP");
        return required;
    }
}

