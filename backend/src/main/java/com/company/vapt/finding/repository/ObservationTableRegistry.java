package com.company.vapt.finding.repository;

import com.company.vapt.report.domain.ReportSectionId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.Map;

/**
 * Authoritative mapping from canonical report section IDs to their dedicated physical observation tables.
 */
@Component
public class ObservationTableRegistry {

    public enum StorageMode { LEGACY, DUAL, SECTION }

    private static final Map<ReportSectionId, String> TABLES = new EnumMap<>(ReportSectionId.class);
    private final StorageMode storageMode;

    static {
        TABLES.put(ReportSectionId.INTERNAL_VA_BRINQA, "internal_va_observation");
        TABLES.put(ReportSectionId.GDP_VA_REPORT, "gcp_va_observation");
        TABLES.put(ReportSectionId.WIZ, "wiz_va_observation");
        TABLES.put(ReportSectionId.APPSEC_FINDINGS_PT, "appsec_findings_observation");
        TABLES.put(ReportSectionId.VERIZON_26_NETWORK_PT, "verizon_network_pt_observation");
        TABLES.put(ReportSectionId.PT_VERIZON_GCP, "verizon_gcp_pt_observation");
    }

    public ObservationTableRegistry() { this("LEGACY"); }

    @Autowired
    public ObservationTableRegistry(@Value("${vapt.observations.storage-mode:legacy}") String configuredMode) {
        try {
            this.storageMode = StorageMode.valueOf(configuredMode.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("vapt.observations.storage-mode must be legacy, dual, or section", invalid);
        }
    }

    public String tableFor(ReportSectionId sectionId) {
        if (sectionId == null) {
            throw new IllegalArgumentException("Report section ID is required");
        }
        if (storageMode != StorageMode.SECTION) return "finding_observation";
        return dedicatedTableFor(sectionId);
    }

    /** Resolves a physical section table regardless of current read mode; used only by backfill/verification. */
    public String dedicatedTableFor(ReportSectionId sectionId) {
        if (sectionId == null) throw new IllegalArgumentException("Report section ID is required");
        String table = TABLES.get(sectionId);
        if (table == null) {
            throw new IllegalArgumentException("No physical observation table configured for section: " + sectionId);
        }
        return table;
    }

    public java.util.List<String> writeTablesFor(ReportSectionId sectionId) {
        String sectionTable = dedicatedTableFor(sectionId);
        return switch (storageMode) {
            case LEGACY -> java.util.List.of("finding_observation");
            // Keep rollback parity live: DUAL reads legacy; SECTION reads the new table.
            case DUAL, SECTION -> java.util.List.of("finding_observation", sectionTable);
        };
    }

    public String tableFor(String sectionId) {
        if (sectionId == null || sectionId.isBlank()) {
            throw new IllegalArgumentException("Report section ID is required");
        }
        return tableFor(ReportSectionId.valueOf(sectionId.trim()));
    }

    public Map<ReportSectionId, String> allTables() {
        return Map.copyOf(TABLES);
    }

    public StorageMode storageMode() { return storageMode; }
}
