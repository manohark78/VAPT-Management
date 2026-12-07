package com.company.vapt.finding.repository;

import com.company.vapt.finding.entity.Finding;
import jakarta.persistence.EntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read-only compatibility facade over the polymorphic view of the six report-specific finding tables. */
@Repository
public class FindingRepository {
    private final EntityManager entityManager;

    public FindingRepository(EntityManager entityManager) { this.entityManager = entityManager; }

    public Optional<Finding> findById(UUID id) { return Optional.ofNullable(entityManager.find(Finding.class, id)); }

    public List<Finding> findByReportTypeAndSourceUidIn(String reportType, Collection<String> identities) {
        if (identities == null || identities.isEmpty()) return List.of();
        return entityManager.createQuery("select f from Finding f where f.reportSection.id=:reportType and f.sourceUid in :identities", Finding.class)
                .setParameter("reportType", reportType).setParameter("identities", identities).getResultList();
    }

    public List<Finding> findByIdIn(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return entityManager.createQuery("select f from Finding f where f.id in :ids", Finding.class).setParameter("ids", ids).getResultList();
    }

    public long countByReportType(String reportType) {
        return entityManager.createQuery("select count(f) from Finding f where f.reportSection.id=:reportType", Long.class)
                .setParameter("reportType", reportType).getSingleResult();
    }

    public Page<Finding> findOpenMissingFromBatch(String reportType, UUID batchId, Pageable pageable) {
        String predicate = "f.reportSection.id=:reportType and f.lifecycleState='OPEN' and not exists (select p.findingId from BatchPresence p where p.batchId=:batchId and p.reportType=:reportType and p.findingId=f.id)";
        throw new UnsupportedOperationException("Use ReportFindingRepository.findOpenMissingFromBatch for " + reportType + " batch " + batchId);
    }
}
