package com.company.vapt.ingestion;

import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.finding.dto.response.FindingRowDto;
import com.company.vapt.finding.service.FindingWorkspaceService;
import com.company.vapt.finding.service.ReportExportService;
import com.company.vapt.report.domain.ReportSectionRegistry;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportSourceExportTest {
    private FindingRowDto finding(Map<String,String> values) {
        var dto = mock(FindingRowDto.class);
        when(dto.sourceValues()).thenReturn(values);
        return dto;
    }

    private XSSFWorkbook export(Stream<FindingRowDto> rows) throws Exception {
        var workspace = mock(FindingWorkspaceService.class);
        var auth = mock(Authentication.class);
        when(workspace.context(auth)).thenReturn(new FindingWorkspaceService.UserContext(1L, "1", false));
        when(workspace.exportRows("internal_va",auth,null)).thenReturn(rows);
        var service = new ReportExportService(workspace, mock(AuditService.class),
                mock(PerformanceTimer.class), new ReportSectionRegistry());
        var buffer = new ByteArrayOutputStream();
        service.writeExcel("internal_va",auth,null,buffer);
        verify(workspace,times(1)).exportRows("internal_va",auth,null);
        return new XSSFWorkbook(new ByteArrayInputStream(buffer.toByteArray()));
    }

    @Test void newColumnAfterStreamingWindowIsInHeaderAndData() throws Exception {
        var existing = finding(Map.of("UID","F-1","AppTag","Application"));
        var last = finding(Map.of("UID","F-2","Scanner Ref","=late","Due date (UTC)","2027-02-01"));
        try (var workbook = export(Stream.concat(Stream.generate(() -> existing).limit(105),Stream.of(last)))) {
            var data = workbook.getSheet("Data");
            assertEquals(107,data.getPhysicalNumberOfRows());
            assertEquals("Due date (UTC)",data.getRow(0).getCell(8).getStringCellValue());
            assertEquals("2027-02-01",data.getRow(106).getCell(8).getStringCellValue());
            assertEquals("Scanner Ref",data.getRow(0).getCell(32).getStringCellValue());
            assertNull(data.getRow(1).getCell(32));
            assertEquals("'=late",data.getRow(106).getCell(32).getStringCellValue());
            assertEquals("A1:AG107",data.getCTWorksheet().getAutoFilter().getRef());
        }
    }

    @Test void standardWorkbookKeepsExistingHeaderAndEmptyExportIsValid() throws Exception {
        try (var workbook = export(Stream.empty())) {
            var header = workbook.getSheet("Data").getRow(0);
            assertEquals(32,header.getLastCellNum());
            assertEquals("IP Address",header.getCell(0).getStringCellValue());
        }
    }
}
