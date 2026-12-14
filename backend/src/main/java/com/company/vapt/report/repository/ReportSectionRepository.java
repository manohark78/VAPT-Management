package com.company.vapt.report.repository;

import com.company.vapt.report.entity.ReportSection;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

@Repository
public interface ReportSectionRepository extends JpaRepository<ReportSection, String> {

    List<ReportSection> findByEnabledTrue();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select section from ReportSection section where section.id = :id")
    Optional<ReportSection> lockById(@Param("id") String id);

}

