package com.company.vapt.finding.domain;

/** Stable event vocabulary persisted by the historical reconciliation workflow and V1. */
public enum FindingEventType {
    BASELINE,
    NEW,
    CARRIED,
    RESOLVED,
    EXISTING_OPEN,
    EXISTING_CLOSED,
    REOPENED,
    RETURNED_UNRESOLVED,
    MISSING_FROM_COMPLETE_SNAPSHOT,
    CLOSED,
    RCA_SUBMITTED,
    RCA_APPROVED,
    RCA_REJECTED;

    public static FindingEventType fromStorage(String value) {
        try {
            return FindingEventType.valueOf(value);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Unsupported finding event type: " + value, invalid);
        }
    }
}
