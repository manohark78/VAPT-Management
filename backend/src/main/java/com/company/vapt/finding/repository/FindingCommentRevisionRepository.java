package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.FindingCommentRevision;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface FindingCommentRevisionRepository extends JpaRepository<FindingCommentRevision, UUID> {
    List<FindingCommentRevision> findByCommentIdOrderByRevisionNumberAsc(UUID commentId);
    long countByCommentId(UUID commentId);
}
