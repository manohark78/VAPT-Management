package com.company.vapt.enrichment.service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public record CmdbVersionSnapshot(
        UUID jasVersionId,
        UUID networkVersionId,
        UUID gcpVersionId,
        UUID headcountVersionId,
        UUID appInventoryVersionId,
        List<String> missingDatasets
) {
    public CmdbVersionSnapshot(UUID jasVersionId, UUID headcountVersionId,
                               UUID appInventoryVersionId, List<String> missingDatasets) {
        this(jasVersionId, null, null, headcountVersionId, appInventoryVersionId, missingDatasets);
    }

    public boolean complete() { return missingDatasets.isEmpty(); }

    public boolean completeFor(String reportSectionId) {
        return missingFor(reportSectionId).isEmpty();
    }

    public List<String> missingFor(String reportSectionId) {
        if ("APPSEC_FINDINGS_PT".equals(reportSectionId)) {
            return missingDatasets.contains("HEADCOUNT") ? List.of("HEADCOUNT") : List.of();
        }
        if ("INTERNAL_VA_BRINQA".equals(reportSectionId)) {
            List<String> required = new ArrayList<>();
            if (missingDatasets.contains("HEADCOUNT")) required.add("HEADCOUNT");
            if (missingDatasets.contains("APP_INVENTORY")) required.add("APP_INVENTORY");
            if (missingDatasets.contains("JAS")) required.add("JAS");
            if (missingDatasets.contains("NETWORK")) required.add("NETWORK");
            if (missingDatasets.contains("GCP")) required.add("GCP");
            return required;
        }
        if ("VERIZON_26_NETWORK_PT".equals(reportSectionId)) {
            List<String> required = new ArrayList<>();
            if (missingDatasets.contains("HEADCOUNT")) required.add("HEADCOUNT");
            if (missingDatasets.contains("APP_INVENTORY")) required.add("APP_INVENTORY");
            if (missingDatasets.contains("NETWORK")) required.add("NETWORK");
            return required;
        }
        List<String> required = new ArrayList<>();
        if (missingDatasets.contains("HEADCOUNT")) required.add("HEADCOUNT");
        if (missingDatasets.contains("APP_INVENTORY")) required.add("APP_INVENTORY");
        if (missingDatasets.contains("GCP")) required.add("GCP");
        return required;
    }
}
