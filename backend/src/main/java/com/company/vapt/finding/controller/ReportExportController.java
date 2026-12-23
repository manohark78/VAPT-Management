package com.company.vapt.finding.controller;

import com.company.vapt.finding.entity.Finding;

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
@PreAuthorize("hasAnyRole('ADMIN','USER')")
public class ReportExportController {
    private final ReportExportService xlsx; private final PowerPointExportService pptx; private final ExportJobService jobs;
    public ReportExportController(ReportExportService xlsx,PowerPointExportService pptx,ExportJobService jobs){this.xlsx=xlsx;this.pptx=pptx;this.jobs=jobs;}
    @PostMapping("/xlsx/jobs")
    public ResponseEntity<com.company.vapt.common.response.ApiResponse<ExportJobService.Job>> createExcelJob(@PathVariable("reportType") String sectionId,Authentication auth,@ModelAttribute ReportExportService.Filters filters){
        var job=jobs.create(sectionId,auth,filters);return ResponseEntity.status(HttpStatus.ACCEPTED).body(com.company.vapt.common.response.ApiResponse.ok(job,correlation()));
    }
    @GetMapping("/xlsx/jobs/{jobId}")
    public ResponseEntity<com.company.vapt.common.response.ApiResponse<ExportJobService.Job>> excelJob(@PathVariable("reportType") String sectionId,@PathVariable UUID jobId,Authentication auth){
        var job=jobs.find(jobId,auth).filter(j->j.reportType().equals(sectionId)).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok(com.company.vapt.common.response.ApiResponse.ok(job,correlation()));
    }
    @GetMapping("/xlsx/jobs/{jobId}/download")
    public ResponseEntity<StreamingResponseBody> downloadExcelJob(@PathVariable("reportType") String sectionId,@PathVariable UUID jobId,Authentication auth){
        var job=jobs.find(jobId,auth).filter(j->j.reportType().equals(sectionId)).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        if(!"COMPLETED".equals(job.status()))throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Export job is not complete");
        StreamingResponseBody body=out->{try(var input=jobs.download(jobId,auth)){input.transferTo(out);}};
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+sectionId+"-data.xlsx\"").body(body);
    }
    @GetMapping("/xlsx")
    public ResponseEntity<StreamingResponseBody> excel(@PathVariable("reportType") String sectionId,Authentication auth,@ModelAttribute ReportExportService.Filters filters){
        jobs.assertNoImportInProgress(sectionId);
        String correlation=correlation(); StreamingResponseBody body=out->{String previous=MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY,correlation);try{xlsx.writeExcel(sectionId,auth,filters,out);}finally{restoreCorrelation(previous);}};
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+sectionId+"-report.xlsx\"").body(body);
    }
    @GetMapping("/pptx")
    public ResponseEntity<StreamingResponseBody> powerpoint(@PathVariable("reportType") String sectionId,Authentication auth,@ModelAttribute ReportExportService.Filters filters){
        jobs.assertNoImportInProgress(sectionId);
        String correlation=correlation(); StreamingResponseBody body=out->{String previous=MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY,correlation);try{pptx.write(sectionId,auth,filters,out);}finally{restoreCorrelation(previous);}};
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.presentationml.presentation"))
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\""+sectionId+"-summary.pptx\"").body(body);
    }
    private String correlation(){String id=MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);return id==null?"SYSTEM":id;}
    private void restoreCorrelation(String previous){if(previous==null)MDC.remove(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);else MDC.put(CorrelationIdFilter.CORRELATION_ID_MDC_KEY,previous);}
}

