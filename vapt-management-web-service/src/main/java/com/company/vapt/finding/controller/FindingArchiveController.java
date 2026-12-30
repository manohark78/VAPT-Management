package com.company.vapt.finding.controller;

import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.common.response.ApiResponse;
import com.company.vapt.finding.service.FindingArchivalService;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Administrator-only controls and read access for archived snapshot lineage. */
@RestController
@RequestMapping("/api/admin/archives")
@PreAuthorize("hasRole('ADMIN')")
public class FindingArchiveController {
    private final FindingArchivalService archives;

    public FindingArchiveController(FindingArchivalService archives) {
        this.archives = archives;
    }

    @PostMapping("/run")
    public ResponseEntity<ApiResponse<FindingArchivalService.ArchivalResult>> run() {
        return ResponseEntity.ok(ApiResponse.ok(archives.archiveOldSnapshots(), correlation()));
    }

    @GetMapping("/{reportType}/{dataType}")
    public ResponseEntity<ApiResponse<FindingArchivalService.ArchivedPage>> page(
            @PathVariable String reportType, @PathVariable String dataType,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(ApiResponse.ok(archives.readArchive(reportType, dataType, page, size), correlation()));
    }

    private String correlation() {
        String value = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return value == null ? "NONE" : value;
    }
}
