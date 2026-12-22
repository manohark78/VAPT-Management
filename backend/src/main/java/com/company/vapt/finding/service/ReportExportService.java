package com.company.vapt.finding.service;

import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.response.PageResponse;
import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.finding.dto.response.*;
import com.company.vapt.report.domain.ReportSectionRegistry;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.company.vapt.common.logging.CorrelationIdFilter;
import java.io.OutputStream;
import java.util.*;

@Service
public class ReportExportService {
    private static final Logger log=LoggerFactory.getLogger(ReportExportService.class);
    private static final int CHUNK=1000;
    private final FindingWorkspaceService workspace;
    private final AuditService audit; private final PerformanceTimer timer; private final ReportSectionRegistry sections;
    public ReportExportService(FindingWorkspaceService workspace,AuditService audit,PerformanceTimer timer,ReportSectionRegistry sections) {
        this.workspace=workspace; this.audit=audit; this.timer=timer; this.sections=sections;
    }

    public void writeExcel(String sectionId,Authentication auth,Filters filter,OutputStream output) throws java.io.IOException {
        String section=sections.resolve(sectionId).name(); var actor=workspace.context(auth); long started=System.nanoTime(); long rows=0;
        try(SXSSFWorkbook book=new SXSSFWorkbook(100)) {
          try {
            book.setCompressTempFiles(true);
            SheetStyles styles=createStyles(book);
            Sheet pivot=book.createSheet("Summary");
            writePivot(pivot,workspace.dashboard(section,auth,filter.application(),filter.appTag(),filter.riskRating(),filter.compliance(),filter.environment(),null,null));
            Sheet pivotRows=null;
            long pivotGroups=0;
            if (!"appsec_findings_pt".equals(section)) {
                pivotRows=book.createSheet("Comments Pivot");
                pivotGroups=writePivotGroups(section,auth,pivotRows,filter,styles);
            }
            Sheet data=book.createSheet("Data");
            List<String> columns=dataColumns(section);
            writeHeader(data,0,columns,styles.header());
            for(int page=0;;page++) {
                String sort=blank(filter.sort())==null?"sourceRowNumber":filter.sort();
                String direction=blank(filter.direction())==null?"asc":filter.direction();
                PageResponse<FindingRowDto> result=workspace.data(section,auth,page,CHUNK,sort,direction,
                        filter.ipAddress(),filter.application(),filter.appTag(),filter.riskRating(),filter.severity(),filter.compliance(),filter.environment(),filter.query());
                for(FindingRowDto finding:result.content()) {
                    int r=(int)rows+1;
                    writeFindingRow(data,r,columns,finding,r%2==0?styles.alternate():styles.body());
                    rows++;
                }
                if(result.last()||result.content().isEmpty()) break;
            }
            formatTable(pivot, Math.max(1,pivot.getLastRowNum()+1), 6, false,styles);
            if (pivotRows!=null) formatTable(pivotRows,Math.max(1,pivotRows.getLastRowNum()+1),9,true,styles);
            formatTable(data,Math.max(1,data.getLastRowNum()+1),columns.size(),true,styles);
            book.write(output); output.flush();
            audit.recordInWorkflowTransaction(actor.actorId(),actor.admin()?"ADMIN":"USER","REPORT_EXPORT_XLSX","REPORT_SECTION",section,"dataRows="+rows+";pivotGroups="+pivotGroups);
            timer.recordDuration("export.xlsx.total",section,"SUCCESS",java.time.Duration.ofNanos(Math.max(0,System.nanoTime()-started)));
          } finally {
            // SXSSF writes worksheet data to temporary files; dispose even when streaming fails.
            book.dispose();
          }
        } catch(java.io.IOException | RuntimeException failure) {
            timer.recordDuration("export.xlsx.total",section,"FAILURE",java.time.Duration.ofNanos(Math.max(0,System.nanoTime()-started)));
            try {
                audit.record(actor.actorId(),actor.admin()?"ADMIN":"USER","REPORT_EXPORT_XLSX_FAILED","REPORT_SECTION",section,"failureType="+failure.getClass().getSimpleName());
            } catch(Exception auditFailure) {
                log.error("operation=report.export_audit event=failed status=FAILURE format=XLSX section={} action=REPORT_EXPORT_XLSX_FAILED correlationId={} failureType={}",
                        section, correlationId(), auditFailure.getClass().getSimpleName());
            }
            throw failure;
        }
    }

    private String correlationId() {
        String id=MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return id==null?"SYSTEM":id;
    }

    private long writePivotGroups(String section,Authentication auth,Sheet sheet,Filters filter,SheetStyles styles) {
        row(sheet,0,styles.header(),"IP Address","Application","AppTag","Critical","High","Medium","Low","Comments","Remediation");
        setColumnWidths(sheet,List.of("IP Address","Application","AppTag","Critical","High","Medium","Low","Comments","Remediation"));
        long total=0;
        for(int page=0;;page++) {
            PageResponse<CommentGroupDto> result=workspace.commentGroups(section,auth,page,100,filter.ipAddress(),
                    filter.application(),filter.appTag(),filter.riskRating(),filter.severity(),filter.compliance(),
                    filter.environment(),filter.query());
            for(CommentGroupDto group:result.content()) {
                String comment=group.commentCount()==0?"No comment yet":Objects.toString(group.latestCommentPreview(),"");
                row(sheet,sheet.getLastRowNum()+1,total%2==0?styles.body():styles.alternate(),group.ipAddress(),group.applicationName(),group.appTag(),
                        group.critical(),group.high(),group.medium(),group.low(),comment,group.remediationSummary());
                total++;
            }
            if(result.last()||result.content().isEmpty()) break;
        }
        return total;
    }
    private List<String> dataColumns(String section) {
        if("appsec_findings_pt".equals(section))
            return new ArrayList<>(List.of("Record Id","Primary Owner","Primary Owner Email","IP or URL","Severity",
                    "Pen Test Number","Detailed Finding","Description","Remediation Status","Remediation Date"));
        List<String> source= new ArrayList<>("internal_va".equals(section)
                ? List.of("Display name","Type","Risk Score","Risk Rating","Compliance Status","Date Created (UTC)",
                    "Targets","IP Address","Results","UID","Asset","Environment","Tu_AppName","AppTags/Findings",
                    "OwnedBy","Email","CM4","CM5","CM6","First found (UTC)","Last found (UTC)","Reintroduced date",
                    "Public Facing Application","Application ID","Plan Application Owner 1","Plan Application Owner 2")
                : List.of("Display name","Type","Risk Score","Risk Rating","Compliance Status","Date Created (UTC)",
                    "Targets","IP Address","Results","UID","Environment","Tu_AppName","AppTags","OwnedBy","Email",
                    "CM4","CM5","CM6","First found (UTC)","Last found (UTC)","Reintroduced date",
                    "Public Facing Application","Application ID","Plan Application Owner 1","Plan Application Owner 2"));
        List<String> ordered=new ArrayList<>(List.of("IP Address","Tu_AppName"));
        source.stream().filter(column->!column.equals("IP Address")&&!column.equals("Tu_AppName")).forEach(ordered::add);
        ordered.addAll(List.of("Remediation Status","Remediation Date","Comment","Comment By","Comment At"));
        return ordered;
    }
    private void writeFindingRow(Sheet sheet,int rowIndex,List<String> columns,FindingRowDto finding,CellStyle style) {
        Map<String,String> source=finding.sourceValues()==null?Map.of():finding.sourceValues();
        Map<String,Object> values=new HashMap<>();
        values.put("Display name",source.getOrDefault("Display name",finding.displayName()));
        values.put("Type",source.getOrDefault("Type",finding.type()));
        values.put("Risk Score",source.getOrDefault("Risk Score",finding.riskScore()));
        values.put("Risk Rating",source.getOrDefault("Risk Rating",finding.riskRating()));
        values.put("Compliance Status",source.getOrDefault("Compliance Status",finding.complianceStatus()));
        values.put("Date Created (UTC)",source.get("Date Created (UTC)"));
        values.put("Targets",source.getOrDefault("Targets",finding.targets()));
        values.put("IP Address",fallback(finding.ipAddress(),"Unidentified"));
        values.put("Results",source.getOrDefault("Results",finding.results()));
        values.put("UID",source.getOrDefault("UID",finding.sourceUid()));
        values.put("Asset",fallback(finding.asset(),"Unidentified"));
        values.put("Environment",fallback(finding.environment(),"Unidentified"));
        values.put("Tu_AppName",fallback(finding.applicationName(),"Unidentified"));
        values.put("AppTags",fallback(finding.appTag(),"Others"));
        values.put("AppTags/Findings",fallback(finding.appTag(),"Others"));
        values.put("OwnedBy",fallback(finding.ownedBy(),"Unidentified"));
        values.put("Email",fallback(finding.ownerEmail(),"Unidentified"));
        values.put("CM4",fallback(finding.cm4(),"Unidentified"));
        values.put("CM5",fallback(finding.cm5(),"Unidentified"));
        values.put("CM6",fallback(finding.cm6(),"Unidentified"));
        values.put("First found (UTC)",source.get("First found (UTC)"));
        values.put("Last found (UTC)",source.get("Last found (UTC)"));
        values.put("Reintroduced date",source.get("Reintroduced date"));
        values.put("Public Facing Application",fallback(finding.publicFacingApplication(),"Unidentified"));
        values.put("Application ID",fallback(finding.applicationId(),"Unidentified"));
        values.put("Plan Application Owner 1",fallback(finding.planApplicationOwner1(),"Unidentified"));
        values.put("Plan Application Owner 2",fallback(finding.planApplicationOwner2(),"Unidentified"));
        values.put("Record Id",source.getOrDefault("Record Id",finding.sourceUid()));
        values.put("Primary Owner",source.getOrDefault("Primary Owner",finding.ownedBy()));
        values.put("Primary Owner Email",fallback(finding.ownerEmail(),"Unidentified"));
        values.put("IP or URL",source.getOrDefault("IP or URL",source.getOrDefault("IP or Url",fallback(finding.ipAddress(),""))));
        values.put("Title",source.getOrDefault("Title",finding.displayName()));
        values.put("Severity",source.getOrDefault("Severity",finding.severity()));
        values.put("Pen Test Number",source.getOrDefault("Pen Test Number",source.getOrDefault("Pen test number","")));
        values.put("Detailed Finding",source.getOrDefault("Detailed Finding",source.getOrDefault("Detailed Finding Description","")));
        values.put("Description",source.getOrDefault("Description",source.getOrDefault("Detailed Finding Description","")));
        values.put("Detailed Finding Description",source.get("Detailed Finding Description"));
        values.put("Remediation Status",finding.remediationAction()==null?"Not started":finding.remediationAction().replace('_',' '));
        values.put("Remediation Date",finding.remediationDate());
        values.put("Comment",finding.latestCommentText());
        values.put("Comment By",finding.latestCommentActorDisplayName());
        values.put("Comment At",finding.latestCommentCreatedAt());
        Object[] row=columns.stream().map(values::get).toArray();
        row(sheet,rowIndex,style,row);
    }
    private void writeHeader(Sheet sheet,int rowIndex,List<String> columns,CellStyle style) {
        row(sheet,rowIndex,style,columns.toArray());
        setColumnWidths(sheet,columns);
    }
    private void setColumnWidths(Sheet sheet,List<String> columns) {
        for(int c=0;c<columns.size();c++) sheet.setColumnWidth(c,Math.min(60,Math.max(14,columns.get(c).length()+3))*256);
    }
    private SheetStyles createStyles(Workbook workbook) {
        CellStyle header=workbook.createCellStyle();
        Font headerFont=workbook.createFont(); headerFont.setBold(true); headerFont.setColor(IndexedColors.WHITE.getIndex());
        header.setFont(headerFont); header.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        header.setFillPattern(FillPatternType.SOLID_FOREGROUND); header.setVerticalAlignment(VerticalAlignment.CENTER);
        header.setWrapText(true);
        CellStyle body=workbook.createCellStyle(); body.setVerticalAlignment(VerticalAlignment.TOP); body.setWrapText(true);
        CellStyle alternate=workbook.createCellStyle(); alternate.cloneStyleFrom(body);
        alternate.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        alternate.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return new SheetStyles(header,body,alternate);
    }
    private void formatTable(Sheet sheet,int rows,int columns,boolean filter,SheetStyles styles) {
        Row heading=sheet.getRow(0);
        if(heading!=null) for(Cell cell:heading) cell.setCellStyle(styles.header());
        for(int r=1;r<rows;r++) {
            Row data=sheet.getRow(r); if(data==null) continue;
            for(Cell cell:data) cell.setCellStyle(r%2==0?styles.alternate():styles.body());
        }
        if(filter&&rows>0&&columns>0) sheet.setAutoFilter(new CellRangeAddress(0,rows-1,0,columns-1));
        sheet.createFreezePane(0,1);
        if(heading!=null) for(int c=0;c<columns;c++) {
            Cell cell=heading.getCell(c); int size=cell==null?14:cell.getStringCellValue().length()+3;
            sheet.setColumnWidth(c,Math.min(60,Math.max(14,size))*256);
        }
        sheet.setDefaultRowHeightInPoints(20);
        if(heading!=null) heading.setHeightInPoints(32);
    }
    private void writePivot(Sheet sheet,DashboardDto dashboard) {
        row(sheet,0,"VAPT Report Summary","Section",dashboard.reportSectionId(),"As Of",dashboard.asOf()); int index=2;
        row(sheet,index++,"Lifecycle","Open",dashboard.openFindings(),"Closed",dashboard.closedFindings());
        index=map(sheet,index,"Risk Rating",dashboard.riskRating()); index=map(sheet,index,"Compliance Status",dashboard.complianceStatus());
        index=map(sheet,index,"Application",dashboard.applications()); index=map(sheet,index,"AppTag",dashboard.appTags());
        index=map(sheet,index,"Environment",dashboard.environments()); index=map(sheet,index,"Risk Score",dashboard.riskScores());
        index=map(sheet,index,"Severity",dashboard.severities()); map(sheet,index,"Remediation",dashboard.remediation());
    }
    private int map(Sheet sheet,int row,String title,Map<String,Long> values) { row(sheet,row++,title,"Count"); for(var entry:values.entrySet()) row(sheet,row++,entry.getKey(),entry.getValue()); return row+1; }
    private void row(Sheet sheet,int index,Object... values) { Row row=sheet.createRow(index); for(int c=0;c<values.length;c++) { Object value=values[c]; Cell cell=row.createCell(c); if(value==null) continue; if(value instanceof Number n) cell.setCellValue(n.doubleValue()); else cell.setCellValue(safe(String.valueOf(value))); } }
    private void row(Sheet sheet,int index,CellStyle style,Object... values) { Row row=sheet.createRow(index); for(int c=0;c<values.length;c++) { Object value=values[c]; Cell cell=row.createCell(c); if(style!=null) cell.setCellStyle(style); if(value==null) continue; if(value instanceof Number n) cell.setCellValue(n.doubleValue()); else cell.setCellValue(safe(String.valueOf(value))); } }
    private static String fallback(String value, String defaultValue) { return value == null || value.isBlank() ? defaultValue : value; }
    private String blank(String value){return value==null||value.isBlank()?null:value.trim();}
    static String safe(String value) { int i=0; while(i<value.length()&&(value.charAt(i)==' '||value.charAt(i)=='\t'||value.charAt(i)=='\r'||value.charAt(i)=='\n')) i++; return i<value.length()&&"=+-@".indexOf(value.charAt(i))>=0?"'"+value:value; }
    public record Filters(String ipAddress,String application,String appTag,String riskRating,String compliance,
            String environment,String query,String severity,String sort,String direction) { }
    private record SheetStyles(CellStyle header,CellStyle body,CellStyle alternate) { }
}

