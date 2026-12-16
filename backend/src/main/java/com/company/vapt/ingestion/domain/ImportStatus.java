package com.company.vapt.ingestion.domain;

/**
 * Controlled state machine statuses for the source file import lifecycle.
 */
public enum ImportStatus {
    RECEIVED,
    VALIDATING,
    STAGING,
    STAGED_PARTIAL,
    MERGED,
    ENRICHING,
    RECONCILING,
    COMMITTED,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == STAGED_PARTIAL || this == MERGED || this == COMMITTED || this == FAILED || this == CANCELLED;
    }
}

