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
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STCellType;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.company.vapt.common.logging.CorrelationIdFilter;
import java.io.OutputStream;
import java.util.*;

@Service
public class ReportExportService {
    private static final Logger log=LoggerFactory.getLogger(ReportExportService.class);
    private static final int PROGRESS_INTERVAL=2000;
    private static final long MAX_DATA_ROWS=1_048_575L; // XLSX worksheet limit minus the header row.
    private final FindingWorkspaceService workspace;
    private final AuditService audit; private final PerformanceTimer timer; private final ReportSectionRegistry sections;
    public ReportExportService(FindingWorkspaceService workspace,AuditService audit,PerformanceTimer timer,ReportSectionRegistry sections) {
        this.workspace=workspace; this.audit=audit; this.timer=timer; this.sections=sections;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void writeExcel(String sectionId,Authentication auth,Filters filter,OutputStream output) throws java.io.IOException {
        writeExcel(sectionId,auth,filter,output,ignored -> {});
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public void writeExcel(String sectionId, Authentication auth, Filters filter, OutputStream output,
            java.util.function.LongConsumer progress) throws java.io.IOException {
        String section=sections.resolve(sectionId).name(); var actor=workspace.context(auth); long started=System.nanoTime(); long rows=0;
        try(SXSSFWorkbook book=new SXSSFWorkbook(100)) {
          try {
            book.setCompressTempFiles(true);
            SheetStyles styles=createStyles(book);
            Sheet data=book.createSheet("Data");
            List<String> columns=dataColumns(section);
            int fixedColumns=columns.size();
            Set<String> known=new HashSet<>(columns);
            known.addAll(List.of("Due date (UTC)","Due Date (UTC)","Due Date","Due date","Display Name","AppTag","AppTags","AppTags/Findings",
                    "IP or Url","Pen test number","Detailed Finding Description","Title","Severity","Hostname"));
            List<Integer> sheetRows=new ArrayList<>();
            int sheetNumber=1;
            int index=0;
            try(var stream=workspace.exportRows(section,auth,filter)) {
                var iterator=stream.iterator();
                while(iterator.hasNext()) {
                    if(index==MAX_DATA_ROWS) {
                        sheetRows.add(index+1);
                        data=book.createSheet("Data "+(++sheetNumber));
                        index=0;
                    }
                    ++index;
                    FindingRowDto finding=iterator.next();
                    if (finding.sourceValues()!=null) {
                        for (String field : finding.sourceValues().keySet()) {
                            if (known.add(field)) {
                                if (columns.size()>=16_384) throw new IllegalStateException("Too many source columns for Excel");
                                columns.add(field);
                            }
                        }
                    }
                    writeFindingRow(data,index,columns,fixedColumns,finding,index%2==0?styles.alternate():styles.body());
                    if(++rows%PROGRESS_INTERVAL==0) progress.accept(rows);
                }
            }
            progress.accept(rows);
            sheetRows.add(index+1);
            // Keep only row zero in each template. SXSSF appends the streamed rows after it.
            // A field first seen in the final row is therefore present on every sheet,
            // without reading unscoped column metadata or executing a second data scan.
            for(int sheet=0;sheet<sheetRows.size();sheet++) {
                writeHeader(book.getXSSFWorkbook().getSheetAt(sheet),columns,styles.header());
                formatTable(book.getSheetAt(sheet),sheetRows.get(sheet),columns.size());
            }
            book.write(output); output.flush();
            audit.recordInWorkflowTransaction(actor.actorId(),actor.admin()?"ADMIN":"USER","REPORT_EXPORT_XLSX","REPORT_SECTION",section,"dataRows="+rows+";sheet=Data");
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

    private static final List<String> WORKFLOW_COLUMNS = List.of(
            "Remediation Status", "Remediation Date", "Comment", "Comment By", "Comment At");

    private List<String> dataColumns(String section) {
        if("appsec_findings_pt".equals(section)) {
            var columns = new ArrayList<>(List.of("Record Id","Primary Owner","Primary Owner Email","CM5","CM6","IP or URL","Severity",
                    "Pen Test Number","Detailed Finding","Description"));
            columns.addAll(WORKFLOW_COLUMNS);
            return columns;
        }
        List<String> source= new ArrayList<>("internal_va".equals(section)
                ? List.of("Display name","Type","Risk Score","Risk Rating","Compliance Status","Date Created (UTC)","Due date (UTC)",
                    "Targets","IP Address","Results","UID","Asset","Environment","Tu_AppName","AppTags/Findings",
                    "OwnedBy","Email","CM4","CM5","CM6","First found (UTC)","Last found (UTC)","Reintroduced date",
                    "Public Facing Application","Application ID","Plan Application Owner 1","Plan Application Owner 2")
                : List.of("Display name","Type","Risk Score","Risk Rating","Compliance Status","Date Created (UTC)","Due date (UTC)",
                    "Targets","IP Address","Results","UID","Environment","Tu_AppName","AppTags","OwnedBy","Email",
                    "CM4","CM5","CM6","First found (UTC)","Last found (UTC)","Reintroduced date",
                    "Public Facing Application","Application ID","Plan Application Owner 1","Plan Application Owner 2"));
        List<String> ordered=new ArrayList<>(List.of("IP Address","Tu_AppName"));
        source.stream().filter(column->!column.equals("IP Address")&&!column.equals("Tu_AppName")).forEach(ordered::add);
        ordered.addAll(WORKFLOW_COLUMNS);
        return ordered;
    }
    private void writeFindingRow(Sheet sheet,int rowIndex,List<String> columns,int fixedColumns,FindingRowDto finding,CellStyle style) {
        Map<String,String> source=finding.sourceValues()==null?Map.of():finding.sourceValues();
        Map<String,Object> values=new HashMap<>();
        values.put("Display name",source.getOrDefault("Display name",finding.displayName()));
        values.put("Type",source.getOrDefault("Type",finding.type()));
        values.put("Risk Score",source.getOrDefault("Risk Score",finding.riskScore()));
        values.put("Risk Rating",source.getOrDefault("Risk Rating",finding.riskRating()));
        values.put("Compliance Status",source.getOrDefault("Compliance Status",finding.complianceStatus()));
        values.put("Date Created (UTC)",source.get("Date Created (UTC)"));
        values.put("Due date (UTC)",source.getOrDefault("Due date (UTC)",source.getOrDefault("Due Date (UTC)",source.getOrDefault("Due Date",source.get("Due date")))));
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
        Object[] row=new Object[columns.size()];
        for(int c=0;c<columns.size();c++) row[c]=c<fixedColumns ? values.get(columns.get(c)) : source.get(columns.get(c));
        row(sheet,rowIndex,style,row);
    }
    private void writeHeader(XSSFSheet sheet,List<String> columns,CellStyle style) {
        var header=sheet.createRow(0);
        for(int c=0;c<columns.size();c++) {
            var cell=header.createCell(c);
            cell.setCellStyle(style);
            cell.getCTCell().setT(STCellType.INLINE_STR);
            cell.getCTCell().addNewIs().setT(excelText(columns.get(c)));
        }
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
    private void formatTable(Sheet sheet,int rows,int columns) {
        sheet.setAutoFilter(new CellRangeAddress(0,rows-1,0,columns-1));
        sheet.createFreezePane(0,1);
        sheet.setDefaultRowHeightInPoints(20);
    }
    private void row(Sheet sheet,int index,CellStyle style,Object... values) { Row row=sheet.createRow(index); for(int c=0;c<values.length;c++) { Object value=values[c]; if(value==null) continue; Cell cell=row.createCell(c); if(style!=null) cell.setCellStyle(style); if(value instanceof Number n) cell.setCellValue(n.doubleValue()); else cell.setCellValue(excelText(value)); } }
    private static String fallback(String value, String defaultValue) { return value == null || value.isBlank() ? defaultValue : value; }
    private static String excelText(Object v) {
        String s=safe(String.valueOf(v));
        return s.length()<=32767?s:s.substring(0,Character.isHighSurrogate(s.charAt(32765))?32765:32766)+"…";
    }
    static String safe(String value) { int i=0; while(i<value.length()&&(value.charAt(i)==' '||value.charAt(i)=='\t'||value.charAt(i)=='\r'||value.charAt(i)=='\n')) i++; return i<value.length()&&"=+-@".indexOf(value.charAt(i))>=0?"'"+value:value; }
    public record Filters(String ipAddress,String application,String appTag,String riskRating,String compliance,
            String environment,String query,String severity,String sort,String direction) { }
    private record SheetStyles(CellStyle header,CellStyle body,CellStyle alternate) { }
}

