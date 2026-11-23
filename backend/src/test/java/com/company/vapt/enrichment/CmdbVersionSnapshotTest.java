package com.company.vapt.enrichment;

import com.company.vapt.enrichment.service.CmdbVersionSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CmdbVersionSnapshotTest {

    @Test
    void internalVaRequiresEachOfItsThreeInventoriesIndependently() {
        assertEquals(List.of("JAS"), snapshot("JAS").missingFor("INTERNAL_VA_BRINQA"));
        assertEquals(List.of("NETWORK"), snapshot("NETWORK").missingFor("INTERNAL_VA_BRINQA"));
        assertEquals(List.of("GCP"), snapshot("GCP").missingFor("INTERNAL_VA_BRINQA"));
    }

    @Test
    void gcpVaAndWizRequireGcpInventoryWithoutJasFallback() {
        CmdbVersionSnapshot missingGcp = snapshot("GCP");
        assertTrue(missingGcp.missingFor("GDP_VA_REPORT").contains("GCP"));
        assertTrue(missingGcp.missingFor("WIZ").contains("GCP"));
        assertTrue(missingGcp.missingFor("PT_VERIZON_GCP").contains("GCP"));
    }

    private CmdbVersionSnapshot snapshot(String missing) {
        return new CmdbVersionSnapshot(null, null, null, null, null, List.of(missing));
    }
}
