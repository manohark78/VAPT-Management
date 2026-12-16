package com.company.vapt.finding.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DuplicateIdentityOutcomeTest {
    @Test
    void duplicateSetPreservesMissingDuplicateAndValidIdentityOutcomes() {
        Set<String> duplicates = Set.of("duplicate-uid");

        assertThat(FindingReconciliationWorker.identityIssue(null, duplicates)).isEqualTo("MISSING_UID");
        assertThat(FindingReconciliationWorker.identityIssue("  ", duplicates)).isEqualTo("MISSING_UID");
        assertThat(FindingReconciliationWorker.identityIssue("duplicate-uid", duplicates)).isEqualTo("DUPLICATE_UID");
        assertThat(FindingReconciliationWorker.identityIssue("unique-uid", duplicates)).isNull();
    }
}
