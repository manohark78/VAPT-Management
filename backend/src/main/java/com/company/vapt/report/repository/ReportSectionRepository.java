package com.company.vapt.report.repository;

import com.company.vapt.report.entity.ReportSection;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ReportSectionRepository extends JpaRepository<ReportSection, String> {

    List<ReportSection> findByEnabledTrue();

}

