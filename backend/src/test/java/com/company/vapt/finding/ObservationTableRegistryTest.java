package com.company.vapt.finding;

import com.company.vapt.finding.repository.ObservationTableRegistry;
import com.company.vapt.report.domain.ReportSectionId;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ObservationTableRegistryTest {
    private final ObservationTableRegistry registry = new ObservationTableRegistry();

    @Test
    void resolvesEveryCanonicalSectionToOneDedicatedTable() {
        assertThat(registry.allTables()).containsExactlyInAnyOrderEntriesOf(java.util.Map.of(
                ReportSectionId.INTERNAL_VA_BRINQA, "internal_va_observation",
                ReportSectionId.GDP_VA_REPORT, "gcp_va_observation",
                ReportSectionId.WIZ, "wiz_va_observation",
                ReportSectionId.APPSEC_FINDINGS_PT, "appsec_findings_observation",
                ReportSectionId.VERIZON_26_NETWORK_PT, "verizon_network_pt_observation",
                ReportSectionId.PT_VERIZON_GCP, "verizon_gcp_pt_observation"));
    }

    @Test
    void rejectsUnknownSectionInsteadOfUsingUserSuppliedTableName() {
        assertThatIllegalArgumentException().isThrownBy(() -> registry.tableFor("FINDING; DROP TABLE finding"));
    }

    @Test
    void requiresExplicitSectionModeAndKeepsRollbackWritesMirrored() {
        var legacy = new ObservationTableRegistry("legacy");
        var dual = new ObservationTableRegistry("dual");
        var section = new ObservationTableRegistry("section");

        assertThat(legacy.tableFor(ReportSectionId.WIZ)).isEqualTo("finding_observation");
        assertThat(dual.tableFor(ReportSectionId.WIZ)).isEqualTo("finding_observation");
        assertThat(dual.writeTablesFor(ReportSectionId.WIZ))
                .containsExactly("finding_observation", "wiz_va_observation");
        assertThat(section.tableFor(ReportSectionId.WIZ)).isEqualTo("wiz_va_observation");
        assertThat(section.writeTablesFor(ReportSectionId.WIZ))
                .containsExactly("finding_observation", "wiz_va_observation");
    }
}
