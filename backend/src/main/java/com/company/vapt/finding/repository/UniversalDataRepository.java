package com.company.vapt.finding.repository;

import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.report.domain.ReportType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

/**
 * Universal database-level paginated Data tab repository for all 6 report types.
 * Pushes filtering, sorting, and LIMIT/OFFSET pagination directly to SQL.
 */
@Repository
public class UniversalDataRepository {

    private final FindingReadRepository findingReadRepository;

    public UniversalDataRepository(FindingReadRepository findingReadRepository) {
        this.findingReadRepository = findingReadRepository;
    }

    public Page<FindingRowDto> getDataPage(
            ReportType reportType,
            boolean admin,
            Long userId,
            String ip,
            String application,
            String appTag,
            String riskRating,
            String severity,
            String compliance,
            String environment,
            String query,
            String sortBy,
            String direction,
            Pageable pageable) {
        return findingReadRepository.findCurrentPage(
                reportType.name(),
                admin,
                userId,
                ip,
                application,
                appTag,
                riskRating,
                compliance,
                environment,
                query,
                severity,
                sortBy,
                direction,
                pageable);
    }
}
