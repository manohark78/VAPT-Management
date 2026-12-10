package com.company.vapt.finding.dto.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

public record FindingRowDto(UUID findingId, String sourceUid, UUID importBatchId, Integer sourceRowNumber,
        String classification, String lifecycleState, Instant observedAt, String type, String port,
        String riskScore, String riskRating, String complianceStatus, String severity, String results,
        String targets, String displayName, String appTag, String ipAddress, String applicationName,
        String environment, String ownedBy, String applicationId, String ownerEmail, String cm4,
        String cm5, String cm6, String planApplicationOwner1, String planApplicationOwner2,
        String remediationAction, LocalDate remediationDate, String latestCommentText,
        String latestCommentActorDisplayName, Instant latestCommentCreatedAt,
        Map<String, String> sourceValues,
        String asset, String publicFacingApplication) {
    public FindingRowDto withLifecycleState(String state) {
        return new FindingRowDto(findingId,sourceUid,importBatchId,sourceRowNumber,classification,state,observedAt,
                type,port,riskScore,riskRating,complianceStatus,severity,results,targets,displayName,appTag,ipAddress,
                applicationName,environment,ownedBy,applicationId,ownerEmail,cm4,cm5,cm6,planApplicationOwner1,
                planApplicationOwner2,remediationAction,remediationDate,latestCommentText,latestCommentActorDisplayName,latestCommentCreatedAt,sourceValues,
                asset,publicFacingApplication);
    }
}

