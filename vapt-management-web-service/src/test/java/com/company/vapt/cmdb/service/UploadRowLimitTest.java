package com.company.vapt.cmdb.service;

import com.company.vapt.ingestion.service.ImportProcessingException;
import com.company.vapt.ingestion.service.ReportFileParser;
import com.company.vapt.ingestion.storage.LocalDiskFileStorageService;
import com.company.vapt.ingestion.storage.StorageProperties;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.workbook.UploadRowLimit;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class UploadRowLimitTest {
    @TempDir Path root;

    @ParameterizedTest
    @ValueSource(strings={".csv",".xls",".xlsx"})
    void checksBoundaryInBothReaders(String extension) throws Exception {
        Path file = root.resolve("test" + extension);
        if (extension.equals(".csv")) {
            Files.writeString(file,"UID,Targets,Risk Rating,Display Name\na,first,High,First\nb,second,Low,Second\n");
        } else {
            try (Workbook book = extension.equals(".xls") ? new HSSFWorkbook() : new XSSFWorkbook();
                 var stream=Files.newOutputStream(file)) {
                var sheet=book.createSheet();
                int i=0;
                for(String value : new String[]{"UID","a","b"}) {
                    var row=sheet.createRow(i++);
                    row.createCell(0).setCellValue(value);
                    row.createCell(1).setCellValue(i==1?"Targets":"sample");
                    row.createCell(2).setCellValue(i==1?"Risk Rating":"High");
                    row.createCell(3).setCellValue(i==1?"Display Name":"Sample finding");
                }
                book.write(stream);
            }
        }
        var props=new StorageProperties();
        props.setRootDir(root.toString());
        var storage=new LocalDiskFileStorageService(props);
        var exact=new UploadRowLimit(3);
        var over=new UploadRowLimit(2);
        new CmdbWorkbookReader(exact).read(file,extension,r->{});
        assertThrows(UploadRowLimit.Exceeded.class,()->new CmdbWorkbookReader(over).read(file,extension,r->{}));
        new ReportFileParser(storage,exact).parse(ReportType.internal_va,file.getFileName().toString(),extension,h->{},()->{},r->{});
        var error=assertThrows(ImportProcessingException.class,()->new ReportFileParser(storage,over)
                .parse(ReportType.internal_va,file.getFileName().toString(),extension,h->{},()->{},r->{}));
        assertEquals("TOO_MANY_ROWS",error.getDiagnosticCode());
    }
}
