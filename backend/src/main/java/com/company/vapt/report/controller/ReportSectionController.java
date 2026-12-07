package com.company.vapt.report.controller;

import com.company.vapt.common.response.ApiResponse;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.report.dto.response.ReportSectionDto;
import com.company.vapt.report.domain.ReportSectionMetadata;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.report.domain.ReportSectionRegistry;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST endpoints for report section metadata.
 * Report-section catalog metadata remains ADMIN-only until an explicit section grant policy exists.
 */
@RestController
@RequestMapping("/api/reports")
@PreAuthorize("hasRole('ADMIN')")
public class ReportSectionController {

    private final ReportSectionRegistry reportSectionRegistry;

    public ReportSectionController(ReportSectionRegistry reportSectionRegistry) {
        this.reportSectionRegistry = reportSectionRegistry;
    }

    /**
     * GET /api/reports
     * Admin: returns all sections (enabled and disabled).
     * Regular users: returns only enabled sections.
     */
    @GetMapping
    public ResponseEntity<ApiResponse<List<ReportSectionDto>>> listSections(
            org.springframework.security.core.Authentication authentication) {

        String correlationId = correlationId();
        boolean isAdmin = authentication != null
                && authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));

        List<ReportSectionMetadata> sections = isAdmin
                ? reportSectionRegistry.getAllSections()
                : reportSectionRegistry.getEnabledSections();
        List<ReportSectionDto> dtos = sections.stream().map(ReportSectionDto::from)
                .toList();

        return ResponseEntity.ok(ApiResponse.ok(dtos, correlationId));
    }

    /**
     * GET /api/reports/{reportType}
     * Returns metadata for a single canonical report type.
     */
    @GetMapping("/{reportType}")
    public ResponseEntity<ApiResponse<ReportSectionDto>> getSection(@PathVariable("reportType") String sectionId) {
        String correlationId = correlationId();

        // Validate that the identifier is a known canonical section
        ReportType reportType = reportSectionRegistry.resolve(sectionId);
        ReportSectionMetadata metadata = reportSectionRegistry.getMetadata(reportType);
        return ResponseEntity.ok(ApiResponse.ok(ReportSectionDto.from(metadata), correlationId));
    }

    private String correlationId() {
        String id = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return id != null ? id : "unknown";
    }
}

