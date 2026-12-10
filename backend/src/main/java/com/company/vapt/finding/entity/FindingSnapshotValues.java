package com.company.vapt.finding.entity;

import java.time.Instant;
import java.time.LocalDate;

/** Values for one validated report row used to update the current finding snapshot. */
public record FindingSnapshotValues(String sourceValues, String riskRating, String riskScore,
        String complianceStatus, String severity, String findingType, String port,
        String results, String targets, String displayName, String appTag, String ipAddress,
        String applicationName, String environment, String ownedBy, String applicationId,
        LocalDate remediationDate, Instant slaDueAt, String ownerEmail, String cm4, String cm5, String cm6,
        String planApplicationOwner1, String planApplicationOwner2,
        String asset, String publicFacingApplication) { }
