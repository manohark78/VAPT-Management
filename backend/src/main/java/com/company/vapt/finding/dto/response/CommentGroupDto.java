package com.company.vapt.finding.dto.response;

import java.time.Instant;
import java.util.Map;

public record CommentGroupDto(String ipAddress,String applicationName,String appTag,
        long critical,long high,long medium,long low,long findingCount,long commentCount,String latestCommentPreview,
        String latestCommentActorDisplayName,Instant latestCommentCreatedAt,String remediationSummary,
        boolean latestCommentCarriedForward,Map<String,Boolean> bulkRemediationAvailableByRisk) { }

