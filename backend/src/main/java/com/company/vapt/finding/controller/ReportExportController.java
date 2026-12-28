package com.company.vapt.finding.controller;

import com.company.vapt.finding.service.ExecutiveSnapshotService.Overview;
import com.company.vapt.common.response.ApiResponse;
import org.springframework.format.annotation.DateTimeFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;

import com.company.vapt.finding.service.PowerPointExportService;
import com.company.vapt.finding.service.ReportExportService;
import com.company.vapt.common.logging.CorrelationIdFilter;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.http.HttpStatus;
import com.company.vapt.finding.service.ExportJobService;
import java.util.UUID;

@RestController
@RequestMapping("/api/reports/{reportType}/exports")
@PreAuthorize("hasAnyRole('ADMIN','USER','EXECUTIVE')")
public class ReportExportController {
    private final ReportExportService xlsx; private final PowerPointExportService pptx; private final ExportJobService jobs;
    public ReportExportController(ReportExportService xlsx,PowerPointExportService pptx,ExportJobService jobs){this.xlsx=xlsx;this.pptx=pptx;this.jobs=jobs;}
    @PostMapping("/xlsx/jobs")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<com.company.vapt.common.response.ApiResponse<ExportJobService.Job>> createExcelJob(@PathVariable("reportType") String sectionId,Authentication auth,@ModelAttribute ReportExportService.Filters filters){
        var job=jobs.create(sectionId,auth,filters);return ResponseEntity.status(HttpStatus.ACCEPTED).body(com.company.vapt.common.response.ApiResponse.ok(job,correlation()));
    }
    @GetMapping("/xlsx/jobs")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public com.company.vapt.common.response.ApiResponse<java.util.List<ExportJobService.Job>> history(@PathVariable String reportType, Authentication auth) {
        return com.company.vapt.common.response.ApiResponse.ok(jobs.history(reportType,auth),correlation());
    }

    @PostMapping("/xlsx/jobs/{jobId}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public com.company.vapt.common.response.ApiResponse<Boolean> cancel(@PathVariable String reportType,@PathVariable UUID jobId,Authentication auth) {
        jobs.cancel(reportType,jobId,auth);
        return com.company.vapt.common.response.ApiResponse.ok(true,correlation());
    }

    @GetMapping("/xlsx/jobs/{jobId}")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<com.company.vapt.common.response.ApiResponse<ExportJobService.Job>> excelJob(@PathVariable("reportType") String sectionId,@PathVariable UUID jobId,Authentication auth){
        var job=jobs.find(jobId,auth).filter(j->j.reportType().equals(jobs.canonical(sectionId))).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok(com.company.vapt.common.response.ApiResponse.ok(job,correlation()));
    }
    @GetMapping("/xlsx/jobs/{jobId}/download")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<StreamingResponseBody> downloadExcelJob(@PathVariable("reportType") String sectionId,@PathVariable UUID jobId,Authentication auth){
        var job=jobs.find(jobId,auth).filter(j->j.reportType().equals(jobs.canonical(sectionId))).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        if(!"COMPLETED".equals(job.status()))throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Export job is not complete");
        StreamingResponseBody body=out->{try(var input=jobs.download(jobId,auth)){input.transferTo(out);}};
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+sectionId+"-data.xlsx\"").body(body);
    }
    @GetMapping("/xlsx")
    @PreAuthorize("hasAnyRole('ADMIN','USER')")
    public ResponseEntity<StreamingResponseBody> excel(@PathVariable("reportType") String sectionId,Authentication auth,@ModelAttribute ReportExportService.Filters filters){
        jobs.assertNoImportInProgress(sectionId);
        String correlation=correlation(); StreamingResponseBody body=out->{String previous=MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY,correlation);try{xlsx.writeExcel(sectionId,auth,filters,out);}finally{restoreCorrelation(previous);}};
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+sectionId+"-report.xlsx\"").body(body);
    }
    @GetMapping("/pptx")
    @PreAuthorize("hasAnyRole('ADMIN','EXECUTIVE')")
    public ResponseEntity<byte[]> powerpoint(@PathVariable("reportType") String sectionId,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate toDate,
            Authentication auth, @ModelAttribute ReportExportService.Filters filters) throws IOException {
        jobs.assertNoImportInProgress(sectionId);
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        pptx.write(sectionId,auth,filters,fromDate,toDate,body);
        return deck(sectionId+"-summary.pptx",body);
    }

    @GetMapping("/snapshot")
    @PreAuthorize("hasAnyRole('ADMIN','EXECUTIVE')")
    public ApiResponse<Overview> snapshot(
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate toDate) {
        return ApiResponse.ok(pptx.overview(fromDate,toDate),correlation());
    }

    @GetMapping("/executive/pptx")
    @PreAuthorize("hasAnyRole('ADMIN','EXECUTIVE')")
    public ResponseEntity<byte[]> executiveDeck(
            @RequestParam(required=false) java.time.Instant snapshotAt,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate toDate,
            Authentication auth) throws IOException {
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        pptx.writeExecutiveDeck(auth,fromDate,toDate,snapshotAt,body);
        return deck("vapt-executive-summary.pptx",body);
    }

    private ResponseEntity<byte[]> deck(String file,ByteArrayOutputStream body) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.presentationml.presentation"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\""+file+"\"").body(body.toByteArray());
    }
    private String correlation(){String id=MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);return id==null?"SYSTEM":id;}
    private void restoreCorrelation(String previous){if(previous==null)MDC.remove(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);else MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY,previous);}
}
