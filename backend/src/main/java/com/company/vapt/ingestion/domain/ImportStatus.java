package com.company.vapt.ingestion.domain;

/**
 * Controlled state machine statuses for the source file import lifecycle.
 */
public enum ImportStatus {
    RECEIVED,
    VALIDATING,
    STAGING,
    REVIEW_REQUIRED,
    STAGED_PARTIAL,
    MERGED,
    ENRICHING,
    RECONCILING,
    COMMITTED,
    ROLLED_BACK,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == ROLLED_BACK || this == STAGED_PARTIAL || this == MERGED || this == COMMITTED || this == FAILED || this == CANCELLED;
    }
}

