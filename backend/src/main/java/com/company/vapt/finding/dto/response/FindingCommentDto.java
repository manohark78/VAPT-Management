package com.company.vapt.finding.dto.response;

import com.company.vapt.finding.entity.FindingComment;
import java.time.Instant;
import java.util.UUID;

public record FindingCommentDto(UUID id, UUID findingId, String ipAddress, String applicationName,
        String appTag, String text, String actorUserId, String actorDisplayName, Instant createdAt, Instant updatedAt,
        boolean deleted, boolean carriedForward) {
    public static FindingCommentDto from(FindingComment c, String actorDisplayName) {
        boolean carriedForward = c.getFinding() != null && c.getCreatedAt().isBefore(c.getFinding().getUpdatedAt());
        return new FindingCommentDto(c.getId(), c.getFinding()==null?null:c.getFinding().getId(),
                c.getIpAddress(), c.getApplicationName(), c.getAppTag(), c.getCommentText(),
                c.getActorUserId(), actorDisplayName, c.getCreatedAt(), c.getUpdatedAt(), c.isDeleted(), carriedForward);
    }
}

