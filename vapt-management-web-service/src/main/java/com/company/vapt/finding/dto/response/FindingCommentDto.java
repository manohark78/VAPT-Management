package com.company.vapt.finding.dto.response;

import com.company.vapt.finding.entity.FindingComment;
import java.time.Instant;
import java.util.UUID;

public record FindingCommentDto(UUID id, UUID findingId, String ipAddress, String applicationName,
        String appTag, String text, String actorUserId, String actorDisplayName, Instant createdAt, Instant updatedAt,
        boolean deleted, boolean carriedForward, long version, boolean canEdit, boolean canDelete) {
    public static FindingCommentDto from(FindingComment c, String actorDisplayName) {
        return from(c, actorDisplayName, null, false);
    }
    public static FindingCommentDto from(FindingComment c, String actorDisplayName, String currentActorId, boolean admin) {
        boolean carriedForward = c.getFinding() != null && c.getCreatedAt().isBefore(c.getFinding().getUpdatedAt());
        boolean findingComment = c.getFinding() != null;
        boolean author = currentActorId != null && currentActorId.equals(c.getActorUserId());
        return new FindingCommentDto(c.getId(), c.getFinding()==null?null:c.getFinding().getId(),
                c.getIpAddress(), c.getApplicationName(), c.getAppTag(), c.getCommentText(),
                c.getActorUserId(), actorDisplayName, c.getCreatedAt(), c.getUpdatedAt(), c.isDeleted(), carriedForward,
                c.getVersion(), findingComment && author && !c.isDeleted(), findingComment && (author || admin) && !c.isDeleted());
    }
}

