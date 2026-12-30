package com.company.vapt.ingestion;

import com.company.vapt.ingestion.service.ImportProcessingException;
import com.company.vapt.ingestion.service.ReportFileParser;
import com.company.vapt.ingestion.service.ReportRecordPersistenceService.SourceRow;
import com.company.vapt.ingestion.storage.LocalDiskFileStorageService;
import com.company.vapt.ingestion.storage.StorageProperties;
import com.company.vapt.report.domain.ReportType;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ReportSchemaEvolutionTest {
    @TempDir Path root;

    private SourceRow parse(ReportType section, String content) {
        StorageProperties properties = new StorageProperties();
        properties.setRootDir(root.toString());
        var storage = new LocalDiskFileStorageService(properties);
        var file = storage.store(section, new ByteArrayInputStream(content.getBytes(UTF_8)),
                "report.csv", "text/csv", "tester");
        var rows = new ArrayList<SourceRow>();
        new ReportFileParser(storage).parse(section, file.storagePath(), ".csv",
                header -> {}, () -> {}, rows::add);
        assertEquals(1, rows.size());
        return rows.getFirst();
    }

    @Test void retainsNewColumnsWithoutOverwritingMappedValues() {
        var row = parse(ReportType.internal_va,
                "UID,Targets,Display Name,Risk Rating,Scanner Ref,CM5,AppTag,Blank Column\n"
                + "A,server,Sample,High,XYZ,Raw value,Original tag,\n");
        assertEquals("A", row.identity());
        assertEquals("XYZ", row.fields().get("Scanner Ref"));
        assertEquals("Raw value", row.fields().get("Source: CM5"));
        assertFalse(row.fields().containsKey("CM5"));
        assertEquals("Original tag", row.fields().get("Source: AppTag"));
        assertTrue(row.fields().containsKey("Blank Column"));
    }

    @Test void refusesConflictingCanonicalAliases() {
        var failure = assertThrows(ImportProcessingException.class, () -> parse(ReportType.wiz_va,
                "UID,Targets,Display Name,Risk Rating,Date Created,Date Created (UTC)\n"
                + "A,server,Sample,High,2025-01-02,2025-01-03\n"));
        assertEquals("AMBIGUOUS_COLUMN", failure.getDiagnosticCode());
    }

    @Test void appSecUsesPrimaryOwnerAndKeepsNewColumns() {
        var row = parse(ReportType.appsec_findings_pt,
                "Record ID,Primary owner,Title,Ticket\nPT-1,alice@example.org,Title text,A123\n");
        assertEquals("PT-1", row.identity());
        assertEquals("alice@example.org", row.fields().get("Primary Owner"));
        assertEquals("A123", row.fields().get("Ticket"));
    }
}
