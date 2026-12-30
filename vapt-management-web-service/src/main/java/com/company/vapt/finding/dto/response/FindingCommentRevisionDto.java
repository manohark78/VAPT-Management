package com.company.vapt.finding.dto.response;

import com.company.vapt.finding.entity.FindingCommentRevision;
import java.time.Instant;
import java.util.UUID;

public record FindingCommentRevisionDto(UUID id, int revisionNumber, String eventType, String text, String actorUserId, String actorDisplayName, Instant createdAt) {
    public static FindingCommentRevisionDto from(FindingCommentRevision r, String actorDisplayName) {
        return new FindingCommentRevisionDto(r.getId(), r.getRevisionNumber(), r.getEventType(), r.getText(), r.getActorUserId(), actorDisplayName, r.getCreatedAt());
    }
}

