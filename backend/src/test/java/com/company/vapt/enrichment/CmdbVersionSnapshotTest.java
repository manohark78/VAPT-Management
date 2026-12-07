package com.company.vapt.enrichment;

import com.company.vapt.enrichment.service.CmdbVersionSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CmdbVersionSnapshotTest {

    @Test
    void internalVaRequiresEachOfItsThreeInventoriesIndependently() {
        assertEquals(List.of("SERVER"), snapshot("SERVER").missingFor("internal_va"));
        assertEquals(List.of("NETWORK"), snapshot("NETWORK").missingFor("internal_va"));
        assertEquals(List.of("GCP"), snapshot("GCP").missingFor("internal_va"));
    }

    @Test
    void gcpVaAndWizRequireGcpInventoryWithoutServerFallback() {
        CmdbVersionSnapshot missingGcp = snapshot("GCP");
        assertTrue(missingGcp.missingFor("gcp_va").contains("GCP"));
        assertTrue(missingGcp.missingFor("wiz_va").contains("GCP"));
        assertTrue(missingGcp.missingFor("verizon_gcp_pt").contains("GCP"));
    }

    private CmdbVersionSnapshot snapshot(String missing) {
        return new CmdbVersionSnapshot(null, null, null, null, null, List.of(missing));
    }
}
