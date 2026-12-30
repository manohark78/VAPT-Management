package com.company.vapt.report;

import com.company.vapt.common.exception.ResourceNotFoundException;
import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.report.domain.ReconciliationType;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.domain.ReportSectionMetadata;
import com.company.vapt.report.domain.ReportSectionRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ReportSectionRegistry - Domain & Registry Unit Tests")
class ReportSectionRegistryTest {

    private ReportSectionRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new ReportSectionRegistry();
    }

    @Test
    @DisplayName("Should register exactly the six canonical report sections")
    void testAllSixReportSectionsRegistered() {
        List<ReportSectionMetadata> sections = registry.getAllSections();
        assertEquals(6, sections.size(), "Registry must contain exactly 6 report sections");

        List<ReportType> expected = List.of(
                ReportType.gcp_va,
                ReportType.internal_va,
                ReportType.wiz_va,
                ReportType.verizon_network_pt,
                ReportType.verizon_gcp_pt,
                ReportType.appsec_findings_pt
        );

        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i), sections.get(i).id(), "Section ordering must match canonical specification");
            assertTrue(sections.get(i).enabled(), "All sections should be enabled by default");
        }
    }

    @Test
    @DisplayName("gcp_va and internal_va must remain strictly independent")
    void testgcpAndInternalBrinqaIndependence() {
        ReportSectionMetadata gcp = registry.getMetadata(ReportType.gcp_va);
        ReportSectionMetadata brinqa = registry.getMetadata(ReportType.internal_va);

        assertNotNull(gcp);
        assertNotNull(brinqa);
        assertNotEquals(gcp.id(), brinqa.id());
        assertNotEquals(gcp.displayName(), brinqa.displayName());
        assertTrue(registry.areDistinctSections(gcp.id(), brinqa.id()));
        assertFalse(registry.areDistinctSections(gcp.id(), gcp.id()));
    }

    @Test
    @DisplayName("Should correctly reflect reconciliation types for general VA/PT vs AppSec")
    void testReconciliationTypeMapping() {
        // First 5 general VA/PT must be UID_BASED
        assertEquals(ReconciliationType.UID_BASED, registry.getMetadata(ReportType.gcp_va).reconciliationType());
        assertEquals(ReconciliationType.UID_BASED, registry.getMetadata(ReportType.internal_va).reconciliationType());
        assertEquals(ReconciliationType.UID_BASED, registry.getMetadata(ReportType.wiz_va).reconciliationType());
        assertEquals(ReconciliationType.UID_BASED, registry.getMetadata(ReportType.verizon_network_pt).reconciliationType());
        assertEquals(ReconciliationType.UID_BASED, registry.getMetadata(ReportType.verizon_gcp_pt).reconciliationType());

        // AppSec must be FINDING_ID_BASED
        assertEquals(ReconciliationType.FINDING_ID_BASED, registry.getMetadata(ReportType.appsec_findings_pt).reconciliationType());
    }

    @Test
    @DisplayName("Should resolve canonical keys and kebab route slugs and reject aliases")
    void testSectionResolutionAndRejection() {
        assertEquals(ReportType.gcp_va, registry.resolve("gcp_va"));
        assertEquals(ReportType.gcp_va, registry.resolve("GCP-VA"));
        assertEquals(ReportType.internal_va, registry.resolve("internal-va"));
        assertEquals(ReportType.wiz_va, registry.resolve("wiz-va"));

        // Unknown identifier should throw ResourceNotFoundException
        ResourceNotFoundException notFoundEx = assertThrows(
                ResourceNotFoundException.class,
                () -> registry.resolve("NON_EXISTENT_SECTION")
        );
        assertTrue(notFoundEx.getMessage().contains("NON_EXISTENT_SECTION"));
        assertThrows(ResourceNotFoundException.class, () -> registry.resolve("obsolete-va-alias"));
        assertThrows(ResourceNotFoundException.class, () -> registry.resolve("internal_va_brinqa"));

        // Blank/null identifier should throw ValidationException
        assertThrows(ValidationException.class, () -> registry.resolve(""));
        assertThrows(ValidationException.class, () -> registry.resolve("   "));
        assertThrows(ValidationException.class, () -> registry.resolve(null));
    }

    @Test
    @DisplayName("isValid should accurately check valid and invalid identifiers")
    void testIsValid() {
        assertTrue(registry.isValid("gcp_va"));
        assertTrue(registry.isValid("internal_va"));
        assertTrue(registry.isValid("wiz-va"));
        assertFalse(registry.isValid("UNKNOWN"));
        assertFalse(registry.isValid(""));
        assertFalse(registry.isValid(null));
    }
}
