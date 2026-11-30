package com.company.vapt.cmdb.repository;

import com.company.vapt.cmdb.entity.CmdbLookupIndexProgress;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface CmdbLookupIndexProgressRepository extends JpaRepository<CmdbLookupIndexProgress, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from CmdbLookupIndexProgress p where p.versionId = :versionId")
    Optional<CmdbLookupIndexProgress> lockByVersionId(@Param("versionId") UUID versionId);
}
