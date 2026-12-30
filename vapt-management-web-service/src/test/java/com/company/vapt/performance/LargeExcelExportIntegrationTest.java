package com.company.vapt.performance;

import com.company.vapt.finding.service.ExportJobService;
import com.company.vapt.finding.service.ReportExportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.xml.sax.Attributes;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.SAXParserFactory;
import java.io.BufferedInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "vapt.export.storage-dir=./target/test-large-exports")
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "vapt.validate.exports", matches = "true")
class LargeExcelExportIntegrationTest {
    private static final int ROWS = 150_123;
    private static final String OWNER = "mapped@example.test";
    @Autowired JdbcTemplate jdbc;
    @Autowired ExportJobService jobs;

    @Test
    void exportAndReadBackAllIdsForAdminAndMappedOwner(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        jdbc.update("insert into app_user(email,password_hash,role,status,created_at,updated_at) values(?,'unused','USER','ACTIVE',now(),now())", OWNER);
        var batch=java.util.UUID.randomUUID();
        jdbc.update("""
                insert into import_internal_va_batch
                  (id,file_name,stored_path,file_hash,file_size,status,complete_snapshot,is_active,active_lock,
                   report_date,uploaded_by,created_at,completed_at,total_rows,accepted_rows)
                values (?,'fixture.csv','fixture.csv',repeat('0',64),1,'COMMITTED',true,true,'internal_va',
                        current_date,'fixture',now(),now(),?,?)
                """,batch,ROWS,ROWS);
        jdbc.update("""
                insert into internal_va_finding
                  (id,uid,display_name,risk_rating,application_name,ip_address,app_tag,owner_email,source_values,
                   lifecycle_state,first_seen_batch_id,last_seen_batch_id,created_at,updated_at)
                select gen_random_uuid(),'XL-'||n,'Finding '||n,'High','Application '||(n%200),
                  '192.0.2.'||(n%254+1),'Demo',case when n%31=0 then ? else 'another@example.test' end,
                  json_build_object('UID','XL-'||n,'Type','Test','Results',repeat('Example evidence ',24)||n)::text,
                  'OPEN',?,?,now(),now()
                from generate_series(1,?) n
                """,OWNER,batch,batch,ROWS);
        jdbc.execute("analyze internal_va_finding");
        verifyDownload(dir, "manohar.kaloni@transunion.com", "ADMIN", 1);
        verifyDownload(dir, OWNER, "USER", 31);
    }

    private void verifyDownload(Path dir, String email, String role, int stride) throws Exception {
        var actor = new TestingAuthenticationToken(email, "", "ROLE_" + role);
        var filters = new ReportExportService.Filters(null,null,null,null,null,null,null,null,null,null);
        long start = System.nanoTime();
        var job = jobs.create("internal-va",actor,filters);
        assertEquals("QUEUED",job.status());
        jobs.runNext();
        var result = jobs.find(job.id(),actor).orElseThrow();
        assertEquals("COMPLETED",result.status(),result.errorMessage());
        assertEquals(ROWS/stride,result.rowsWritten());
        Path local = dir.resolve(role + ".xlsx");
        try (var in = jobs.download(job.id(),actor)) {
            Files.copy(in,local);
        }
        long generated = (System.nanoTime()-start)/1_000_000;
        try (var zip = new ZipFile(local.toFile())) {
            assertEquals(1, zip.stream().filter(e -> e.getName().matches("xl/worksheets/sheet[0-9]+[.]xml")).count());
            try (var workbook = zip.getInputStream(zip.getEntry("xl/workbook.xml"))) {
                assertTrue(new String(workbook.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).contains("name=\"Data\""));
            }
            var rows = new UidReader(stride);
            try (var input = new BufferedInputStream(zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")))) {
                SAXParserFactory.newInstance().newSAXParser().parse(input,rows);
            }
            assertEquals(1+ROWS/stride,rows.row);
            assertEquals(ROWS/stride,rows.found.cardinality());
            assertTrue(rows.filter);
            System.out.printf("EXCEL_CHECK role=%s uniqueIds=%d bytes=%d generationAndCopyMs=%d heapLimitMiB=%d%n",
                    role,rows.found.cardinality(),Files.size(local),generated,Runtime.getRuntime().maxMemory()/1048576);
        }
    }

    // Read the streamed workbook without materializing millions of cells in a second workbook.
    private static class UidReader extends DefaultHandler {
        final int stride;
        final BitSet found = new BitSet(ROWS+1);
        final StringBuilder text = new StringBuilder();
        int row;
        int col;
        int uidColumn = -1;
        boolean filter;
        boolean capture;
        UidReader(int stride) { this.stride=stride; }

        @Override public void startElement(String uri, String local, String name, Attributes attrs) {
            if (name.equals("row")) { ++row; col=0; }
            if (name.equals("c")) {
                // Blank cells can be omitted entirely in a streamed worksheet.
                String ref = attrs.getValue("r");
                col = 0;
                for (int i=0; i<ref.length() && Character.isLetter(ref.charAt(i)); i++)
                    col = col * 26 + ref.charAt(i) - 'A' + 1;
                text.setLength(0);
            }
            if (name.equals("t")) capture = row==1 || col==uidColumn;
            if (name.equals("autoFilter")) filter=attrs.getValue("ref").endsWith(String.valueOf(1+ROWS/stride));
        }
        @Override public void characters(char[] chars, int start, int size) {
            if (capture) text.append(chars,start,size);
        }
        @Override public void endElement(String uri, String local, String name) {
            if (!name.equals("t") || !capture) return;
            capture=false;
            if (row==1) {
                if ("UID".contentEquals(text)) uidColumn=col;
            } else {
                assertTrue(text.toString().startsWith("XL-"));
                int n=Integer.parseInt(text,3,text.length(),10);
                assertTrue(n>=1 && n<=ROWS && n%stride==0);
                assertFalse(found.get(n));
                found.set(n);
            }
        }
    }
}
