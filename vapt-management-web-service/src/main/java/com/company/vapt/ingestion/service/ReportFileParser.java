package com.company.vapt.ingestion.service;

import com.company.vapt.finding.entity.Finding;

import com.company.vapt.ingestion.storage.FileStorageService;
import com.company.vapt.report.domain.ReportType;
import com.company.vapt.workbook.WorkbookReader;
import com.company.vapt.workbook.UploadRowLimit;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.hssf.eventusermodel.FormatTrackingHSSFListener;
import org.apache.poi.hssf.eventusermodel.HSSFEventFactory;
import org.apache.poi.hssf.eventusermodel.HSSFListener;
import org.apache.poi.hssf.eventusermodel.HSSFRequest;
import org.apache.poi.hssf.eventusermodel.MissingRecordAwareHSSFListener;
import org.apache.poi.hssf.eventusermodel.dummyrecord.LastCellOfRowDummyRecord;
import org.apache.poi.hssf.eventusermodel.dummyrecord.MissingCellDummyRecord;
import org.apache.poi.hssf.record.*;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.company.vapt.common.logging.SanitizedLogException;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

/** Streaming CSV and bounded, section-aware Excel source parser. */
@Service
public class ReportFileParser {
    private static final Logger log = LoggerFactory.getLogger(ReportFileParser.class);

    private static final int HEADER_SCAN_LIMIT = 100;
    private static final int MAX_COLUMNS = 512;
    private static final Map<String, String> GENERAL_FIELDS = Map.ofEntries(
            Map.entry("display name", "Display Name"),
            Map.entry("type", "Type"),
            Map.entry("risk score", "Risk Score"),
            Map.entry("risk rating", "Risk Rating"),
            Map.entry("compliance status", "Compliance Status"),
            Map.entry("date created (utc)", "Date Created (UTC)"),
            Map.entry("date created", "Date Created (UTC)"),
            Map.entry("due date (utc)", "Due date (UTC)"),
            Map.entry("due date", "Due date (UTC)"),
            Map.entry("first found (utc)", "First found (UTC)"),
            Map.entry("first found", "First found (UTC)"),
            Map.entry("last found (utc)", "Last found (UTC)"),
            Map.entry("last found", "Last found (UTC)"),
            Map.entry("reintroduced date", "Reintroduced date"),
            Map.entry("uid", "UID"),
            Map.entry("results", "Results"),
            Map.entry("targets", "Targets"),
            Map.entry("port", "Port"),
            Map.entry("hostname", "Hostname"),
            Map.entry("severity", "Severity")
    );
    private static final Map<String, String> APPSEC_FIELDS = Map.of(
            "record id", "Record Id", "primary owner", "Primary Owner",
            "title", "Title", "severity", "Severity", "detailed finding description", "Detailed Finding Description",
            "public facing application", "Public Facing Application");

    // Keep source columns distinct from derived, mapped and workflow values. A raw field
    // named CM5, for instance, must never be interpreted as an approved CMDB mapping.
    private static final Set<String> RESERVED_FIELDS = Set.of(
            "apptag", "apptags", "apptagsfindings", "ipaddress", "asset", "environment",
            "tuappname", "ownedby", "email", "cm4", "cm5", "cm6", "applicationid",
            "planapplicationowner1", "planapplicationowner2", "publicfacingapplication",
            "primaryowner", "remediationdate", "remediationstatus", "remediationaction",
            "latestcomment", "comment", "commentby", "commentat", "owneremail", "primaryowneremail");

    private final FileStorageService fileStorageService;

    private final UploadRowLimit rowLimit;

    public ReportFileParser(FileStorageService fileStorageService) {
        this(fileStorageService, new UploadRowLimit(UploadRowLimit.DEFAULT));
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ReportFileParser(FileStorageService fileStorageService, UploadRowLimit rowLimit) {
        this.fileStorageService = fileStorageService;
        this.rowLimit = rowLimit;
    }

    private void checkRows(long rows) {
        try {
            rowLimit.check(rows);
        } catch (UploadRowLimit.Exceeded limit) {
            throw new ImportProcessingException("VALIDATING", "TOO_MANY_ROWS", limit.getMessage());
        }
    }

    public void parse(ReportType sectionId, String storagePath, String extension,
                      Consumer<Header> headerConsumer, Runnable rowStarted,
                      Consumer<ReportRecordPersistenceService.SourceRow> rowConsumer) {
        long startedNanos = System.nanoTime();
        java.time.Instant startedAt = java.time.Instant.now();
        Path path = fileStorageService.resolvePath(storagePath);
        String detected;
        try {
            detected = detectFormat(path);
        } catch (RuntimeException failure) {
            log.warn("operation=file.detection event=completed status=FAILED reportType={} errorType={}",
                    sectionId, failure.getClass().getSimpleName());
            throw failure;
        }
        // The file signature is authoritative. Renamed extensions are accepted when the content is supported.
        log.info("operation=file.detection event=completed status=SUCCESS reportType={} detectedFormat={}", sectionId, detected);
        log.info("operation=file.parsing event=started status=RUNNING reportType={} parser={}", sectionId, detected);
        java.util.concurrent.atomic.AtomicLong parsedRows = new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.atomic.AtomicLong rowConsumerNanos = new java.util.concurrent.atomic.AtomicLong();
        Consumer<ReportRecordPersistenceService.SourceRow> countedRow = row -> {
            parsedRows.incrementAndGet();
            long callbackStarted = System.nanoTime();
            try {
                rowConsumer.accept(row);
            } finally {
                rowConsumerNanos.addAndGet(System.nanoTime() - callbackStarted);
            }
        };
        try {
            if (".csv".equals(detected)) {
                parseCsv(sectionId, path, headerConsumer, rowStarted, countedRow);
            } else if (".xlsx".equals(detected)) {
                parseXlsx(sectionId, path, headerConsumer, rowStarted, countedRow);
            } else {
                parseXls(sectionId, path, headerConsumer, rowStarted, countedRow);
            }
        } catch (RuntimeException failure) {
            long durationMs = Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L);
            long rowConsumerDurationMs = Math.max(0, rowConsumerNanos.get() / 1_000_000L);
            log.error("operation=file.parsing event=completed status=FAILED reportType={} parser={} rowsParsed={} startedAt={} completedAt={} durationMs={} parserWorkMs={} rowConsumerMs={} errorType={}",
                    sectionId, detected, parsedRows.get(), startedAt, java.time.Instant.now(), durationMs,
                    Math.max(0, durationMs - rowConsumerDurationMs), rowConsumerDurationMs, failure.getClass().getSimpleName(),
                    SanitizedLogException.from(failure));
            throw failure;
        }
        long durationMs = Math.max(0, (System.nanoTime() - startedNanos) / 1_000_000L);
        long rowConsumerDurationMs = Math.max(0, rowConsumerNanos.get() / 1_000_000L);
        log.info("operation=file.parsing event=completed status=SUCCESS reportType={} parser={} rowsParsed={} startedAt={} completedAt={} durationMs={} parserWorkMs={} rowConsumerMs={}",
                sectionId, detected, parsedRows.get(), startedAt, java.time.Instant.now(), durationMs,
                Math.max(0, durationMs - rowConsumerDurationMs), rowConsumerDurationMs);
    }

    private String detectFormat(Path path) {
        try {
            return WorkbookReader.detectFormat(path);
        } catch (IllegalArgumentException failure) {
            throw new ImportProcessingException("VALIDATING", "UNSUPPORTED_FORMAT",
                    "The uploaded content is not a readable CSV, XLS, or XLSX file.", failure);
        }
    }

    private void parseCsv(ReportType sectionId, Path path, Consumer<Header> headerConsumer, Runnable rowStarted,
                          Consumer<ReportRecordPersistenceService.SourceRow> rowConsumer) {
        try (InputStream in = java.nio.file.Files.newInputStream(path);
             InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8.newDecoder()
                     .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
             CSVParser parser = CSVFormat.DEFAULT.builder().setIgnoreEmptyLines(false).build().parse(reader)) {
            Iterator<CSVRecord> iterator = parser.iterator();
            List<List<String>> candidates = new ArrayList<>();
            int scanned = 0;
            int headerIndex = -1;
            List<String> rawHeaders = null;
            while (iterator.hasNext() && scanned < HEADER_SCAN_LIMIT) {
                CSVRecord record = iterator.next();
                checkRows(record.getRecordNumber());
                List<String> values = values(record);
                candidates.add(values);
                if (containsIdentityHeader(sectionId, values)) {
                    if (headerIndex >= 0) throw headerAmbiguous("CSV");
                    headerIndex = scanned;
                    rawHeaders = values;
                }
                scanned++;
            }
            if (headerIndex < 0) throw missingIdentityHeader(sectionId);
            Header header = makeHeader(sectionId, rawHeaders, headerIndex + 1);
            headerConsumer.accept(header);
            for (int i = headerIndex + 1; i < candidates.size(); i++) emitCsvRow(candidates.get(i), i + 1, header, rowStarted, rowConsumer);
            while (iterator.hasNext()) {
                CSVRecord record = iterator.next();
                checkRows(record.getRecordNumber());
                emitCsvRow(values(record), (int) record.getRecordNumber(), header, rowStarted, rowConsumer);
            }
        } catch (ImportProcessingException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportProcessingException("STAGING", "CSV_PARSE_FAILED", "CSV parsing failed. Check its encoding and row structure.", e);
        }
    }

    /** Reads XLS with POI's event model; rows are emitted as cell records arrive. */
    private void parseXls(ReportType sectionId, Path path, Consumer<Header> headerConsumer, Runnable rowStarted,
                          Consumer<ReportRecordPersistenceService.SourceRow> rowConsumer) {
        try {
            List<SheetHeader> candidates;
            try (POIFSFileSystem fileSystem = new POIFSFileSystem(path.toFile(), true)) {
                XlsEventCollector scan = new XlsEventCollector(sectionId, -1, -1, null, null, null);
                processXls(fileSystem, scan);
                scan.finish();
                candidates = scan.headers;
            }
            if (candidates.isEmpty()) throw missingIdentityHeader(sectionId);
            if (candidates.size() > 1) {
                throw new ImportProcessingException("VALIDATING", "AMBIGUOUS_WORKSHEET",
                        "More than one worksheet or header row contains the section identity column.");
            }
            SheetHeader candidate = candidates.get(0);
            Header header = makeHeader(sectionId, candidate.headers(), candidate.headerRow() + 1);
            headerConsumer.accept(header);
            try (POIFSFileSystem fileSystem = new POIFSFileSystem(path.toFile(), true)) {
                XlsEventCollector data = new XlsEventCollector(sectionId, candidate.sheetIndex(), candidate.headerRow(),
                        header, rowStarted, rowConsumer);
                processXls(fileSystem, data);
                data.finish();
            }
        } catch (ImportProcessingException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportProcessingException("STAGING", "WORKBOOK_PARSE_FAILED",
                    "Excel workbook parsing failed. Check that the workbook is readable and unencrypted.", e);
        }
    }

    private void processXls(POIFSFileSystem fileSystem, XlsEventCollector collector) throws IOException {
        MissingRecordAwareHSSFListener missingCells = new MissingRecordAwareHSSFListener(collector);
        FormatTrackingHSSFListener formatting = new FormatTrackingHSSFListener(missingCells, Locale.ROOT);
        collector.setFormatting(formatting);
        HSSFRequest request = new HSSFRequest();
        request.addListenerForAllRecords(formatting);
        new HSSFEventFactory().processWorkbookEvents(request, fileSystem);
    }

    /** Reads XLSX through POI's SAX event model so worksheet rows are not materialised in memory. */
    private void parseXlsx(ReportType sectionId, Path path, Consumer<Header> headerConsumer, Runnable rowStarted,
                          Consumer<ReportRecordPersistenceService.SourceRow> rowConsumer) {
        try (OPCPackage pkg = OPCPackage.open(path.toFile(), PackageAccess.READ)) {
            XSSFReader workbookReader = new XSSFReader(pkg);
            StylesTable styles = workbookReader.getStylesTable();
            SharedStrings sharedStrings = new ReadOnlySharedStringsTable(pkg);
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            List<StreamingSheetHeader> candidates = new ArrayList<>();
            XSSFReader.SheetIterator scanSheets = workbookReader.getSheetIterator();
            int sheetIndex = 0;
            while (scanSheets.hasNext()) {
                InputStream sheet = scanSheets.next();
                String sheetName = scanSheets.getSheetName();
                try (sheet) {
                    ScanHandler handler = new ScanHandler(sectionId, sheetIndex, sheetName);
                    try {
                        parseSheetXml(sheet, styles, sharedStrings, formatter, handler);
                    } catch (StopSheetScan ignored) {
                        // Header discovery is limited to the first 100 physical rows of each worksheet.
                    }
                    candidates.addAll(handler.headers);
                    sheetIndex++;
                }
            }
            if (candidates.isEmpty()) throw missingIdentityHeader(sectionId);
            if (candidates.size() > 1) {
                throw new ImportProcessingException("VALIDATING", "AMBIGUOUS_WORKSHEET",
                        "More than one worksheet or header row contains the section identity column.");
            }
            StreamingSheetHeader candidate = candidates.get(0);
            Header header = makeHeader(sectionId, candidate.headers(), candidate.headerRow() + 1);
            headerConsumer.accept(header);
            XSSFReader.SheetIterator dataSheets = workbookReader.getSheetIterator();
            for (int index = 0; dataSheets.hasNext(); index++) {
                InputStream sheet = dataSheets.next();
                try (sheet) {
                    if (index == candidate.sheetIndex()) {
                        DataHandler data = new DataHandler(candidate.headerRow(), header, rowStarted, rowConsumer);
                        if (sectionId != ReportType.appsec_findings_pt && header.columns().contains("Due date (UTC)")) {
                            try (InputStream info=workbookReader.getWorkbookData()) {
                                var props=XMLHelper.newDocumentBuilder().parse(info).getElementsByTagNameNS("*","workbookPr");
                                if(props.getLength()>0) {
                                    String flag=((org.w3c.dom.Element)props.item(0)).getAttribute("date1904");
                                    data.use1904="1".equals(flag) || "true".equalsIgnoreCase(flag);
                                }
                            }
                            formatter=data.dates;
                        }
                        parseSheetXml(sheet, styles, sharedStrings, formatter, data);
                        return;
                    }
                }
            }
            throw new ImportProcessingException("VALIDATING", "WORKSHEET_NOT_FOUND", "The identified worksheet could not be read.");
        } catch (ImportProcessingException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportProcessingException("STAGING", "WORKBOOK_PARSE_FAILED",
                    "Excel workbook parsing failed. Check that the workbook is readable and unencrypted.", e);
        }
    }

    private void parseSheetXml(InputStream sheet, StylesTable styles, SharedStrings strings,
                               DataFormatter formatter, XSSFSheetXMLHandler.SheetContentsHandler handler) throws Exception {
        XMLReader xmlReader = XMLHelper.newXMLReader();
        xmlReader.setContentHandler(new XSSFSheetXMLHandler(styles, strings, handler, formatter, false));
        xmlReader.parse(new InputSource(sheet));
    }

    private List<String> values(CSVRecord record) {
        if (record.size() > MAX_COLUMNS) {
            throw new ImportProcessingException("STAGING", "TOO_MANY_COLUMNS", "A CSV row contains too many columns.");
        }
        List<String> values = new ArrayList<>(record.size());
        for (int i = 0; i < record.size(); i++) values.add(record.get(i));
        return values;
    }

    private void emitCsvRow(List<String> values, int rowNumber, Header header, Runnable rowStarted,
                            Consumer<ReportRecordPersistenceService.SourceRow> consumer) {
        emitRow(values, rowNumber, header, rowStarted, consumer);
    }

    private void emitRow(List<String> values, int rowNumber, Header header, Runnable rowStarted,
                         Consumer<ReportRecordPersistenceService.SourceRow> consumer) {
        if (WorkbookReader.isBlankRow(values)) return;
        if (WorkbookReader.isFooterRow(values)) return;
        rowStarted.run();
        if (values.size() > header.columns().size()) {
            for (int i = header.columns().size(); i < values.size(); i++) {
                if (!values.get(i).isBlank()) throw rowError(rowNumber, "an unnamed column contains data");
            }
        }
        String identity = Objects.toString(valueAt(values, header.identityColumn()), "").trim();
        if (identity.isEmpty() && "Record Id".equals(header.identityName())) {
            throw rowError(rowNumber, header.identityName() + " is required");
        }
        if (identity.length() > 1000) throw rowError(rowNumber, header.identityName() + " exceeds the supported length");
        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 0; i < header.columns().size(); i++) {
            String canonical = header.columns().get(i);
            if (header.sectionId()==ReportType.appsec_findings_pt && canonical!=null
                    && ("Due date (UTC)".equalsIgnoreCase(canonical) || "Due date".equalsIgnoreCase(canonical))) continue;
            if (canonical != null) fields.put(canonical, valueAt(values, i));
        }
        String displayName = fields.get("Display Name") != null ? fields.get("Display Name") : fields.get("Display name");
        if (displayName != null && !displayName.isBlank()) {
            fields.put("Display Name", displayName);
            fields.put("Display name", displayName);
            if (header.identityName().equals("UID")) {
                String derived = AppTagDerivation.derive(displayName);
                fields.put("AppTag", derived);
                fields.put("AppTags", derived);
                if (header.sectionId() == ReportType.internal_va) {
                    fields.put("AppTags/Findings", derived);
                }
            }
        }
        consumer.accept(new ReportRecordPersistenceService.SourceRow(rowNumber, identity, fields));
    }

    private String valueAt(List<String> values, int index) {
        return index >= values.size() ? null : WorkbookReader.cellValue(values.get(index));
    }

    private Header makeHeader(ReportType sectionId, List<String> raw, int rowNumber) {
        if (raw == null || raw.isEmpty() || raw.size() > MAX_COLUMNS) {
            throw new ImportProcessingException("VALIDATING", "INVALID_HEADER", "The report header is empty or contains too many columns.");
        }
        Set<String> seen = new HashSet<>();
        Set<String> mapped = new HashSet<>();
        List<String> columns = new ArrayList<>(raw.size());
        int identityColumn = -1;
        String identityName = sectionId == ReportType.appsec_findings_pt ? "Record Id" : "UID";
        for (int i = 0; i < raw.size(); i++) {
            String original = raw.get(i) == null ? "" : raw.get(i).replace("\uFEFF", "").trim();
            if (original.isEmpty()) throw new ImportProcessingException("VALIDATING", "BLANK_HEADER", "The report header contains a blank column name.");
            String key = normalizeHeader(original);
            if (!seen.add(key.isEmpty() ? original.toLowerCase(Locale.ROOT) : key))
                throw new ImportProcessingException("VALIDATING", "DUPLICATE_HEADER", "The report header contains duplicate column names.");
            String canonical = canonicalField(sectionId, key);
            if (sectionId == ReportType.appsec_findings_pt && "Due date (UTC)".equals(canonicalField(ReportType.internal_va, key)))
                canonical = "Due date (UTC)";
            if (canonical == null) {
                canonical = RESERVED_FIELDS.contains(key) ? "Source: " + original : original;
            }
            if (!mapped.add(canonical.toLowerCase(Locale.ROOT))) {
                throw new ImportProcessingException("VALIDATING", "AMBIGUOUS_COLUMN",
                        "Multiple columns map to the same report field. Keep only one alias per field.");
            }
            columns.add(canonical);
            if (normalizeHeader(identityName).equals(key)) identityColumn = i;
        }
        if (identityColumn < 0) throw missingIdentityHeader(sectionId);
        Set<String> required = sectionId == ReportType.appsec_findings_pt
                ? Set.of("Record Id", "Primary Owner", "Title")
                : Set.of("UID", "Targets", "Display Name", "Risk Rating");
        Set<String> present = new HashSet<>(columns);
        Set<String> missing = new LinkedHashSet<>(required);
        missing.removeAll(present);
        if (!missing.isEmpty()) {
            throw new ImportProcessingException("VALIDATING", "REQUIRED_COLUMNS_MISSING",
                    "Required report columns are missing: " + String.join(", ", missing));
        }
        return new Header(sectionId, columns, identityColumn, identityName, rowNumber);
    }

    private boolean containsIdentityHeader(ReportType sectionId, List<String> values) {
        String identity = normalizeHeader(sectionId == ReportType.appsec_findings_pt ? "Record Id" : "UID");
        return values.stream().filter(Objects::nonNull).anyMatch(value -> normalizeHeader(value).equals(identity));
    }

    private String canonicalField(ReportType sectionId, String normalized) {
        Map<String, String> recognized = sectionId == ReportType.appsec_findings_pt ? APPSEC_FIELDS : GENERAL_FIELDS;
        return recognized.entrySet().stream()
                .filter(entry -> normalizeHeader(entry.getKey()).equals(normalized))
                .map(Map.Entry::getValue)
                .findFirst().orElse(null);
    }

    private String normalizeHeader(String value) {
        return WorkbookReader.normalizeHeader(value);
    }

    private ImportProcessingException missingIdentityHeader(ReportType sectionId) {
        String identity = sectionId == ReportType.appsec_findings_pt ? "Record Id" : "UID";
        return new ImportProcessingException("VALIDATING", "IDENTITY_HEADER_MISSING",
                "Could not confidently identify the report header. A " + identity + " column is required.");
    }

    private ImportProcessingException headerAmbiguous(String format) {
        return new ImportProcessingException("VALIDATING", "AMBIGUOUS_HEADER",
                "More than one possible header row was found in the " + format + " file.");
    }

    private ImportProcessingException rowError(int row, String detail) {
        return new ImportProcessingException("STAGING", "INVALID_ROW", "Row " + row + ": " + detail + ".");
    }

    private record SheetHeader(int sheetIndex, int headerRow, List<String> headers) { }
    private record StreamingSheetHeader(int sheetIndex, String sheetName, int headerRow, List<String> headers) { }
    public record Header(ReportType sectionId, List<String> columns, int identityColumn, String identityName, int rowNumber) { }

    private final class ScanHandler implements XSSFSheetXMLHandler.SheetContentsHandler {
        private final ReportType sectionId;
        private final int sheetIndex;
        private final String sheetName;
        private final List<StreamingSheetHeader> headers = new ArrayList<>();
        private final List<String> row = new ArrayList<>();

        private ScanHandler(ReportType sectionId, int sheetIndex, String sheetName) {
            this.sectionId = sectionId;
            this.sheetIndex = sheetIndex;
            this.sheetName = sheetName;
        }

        @Override public void startRow(int rowNum) { row.clear(); }

        @Override public void cell(String cellReference, String formattedValue, XSSFComment comment) {
            int column = cellReference == null ? row.size() : new CellReference(cellReference).getCol();
            if (column >= MAX_COLUMNS) throw new ImportProcessingException("VALIDATING", "TOO_MANY_COLUMNS", "A worksheet row contains too many columns.");
            while (row.size() <= column) row.add("");
            row.set(column, formattedValue == null ? "" : formattedValue);
        }

        @Override public void endRow(int rowNum) {
            if (rowNum < HEADER_SCAN_LIMIT && containsIdentityHeader(sectionId, row)) {
                headers.add(new StreamingSheetHeader(sheetIndex, sheetName, rowNum, List.copyOf(row)));
            }
            if (rowNum + 1 >= HEADER_SCAN_LIMIT) throw new StopSheetScan();
        }
    }

    // Excel display formats can hide the year, time or day/month order. Keep the
    // underlying date for this column only, without changing formatting of other cells.
    private static String excelDate(double serial, boolean use1904) {
        var value=org.apache.poi.ss.usermodel.DateUtil.getLocalDateTime(serial,use1904);
        if(value==null) return null;
        return value.toLocalTime().equals(java.time.LocalTime.MIDNIGHT)
                ? value.toLocalDate().toString() : value.toString();
    }

    private static final class ScannerFormatter extends DataFormatter {
        Double date;
        ScannerFormatter() { super(Locale.ROOT); }
        @Override public String formatRawCellContents(double value,int index,String format) {
            date=org.apache.poi.ss.usermodel.DateUtil.isADateFormat(index,format) ? value : null;
            return super.formatRawCellContents(value,index,format);
        }
    }

    private final class DataHandler implements XSSFSheetXMLHandler.SheetContentsHandler {
        private final int headerRow;
        private final Header header;
        private final Runnable rowStarted;
        private final Consumer<ReportRecordPersistenceService.SourceRow> rowConsumer;
        private final List<String> row = new ArrayList<>();

        private long rowsRead;

        private final ScannerFormatter dates=new ScannerFormatter();
        private boolean use1904;

        private DataHandler(int headerRow, Header header, Runnable rowStarted,
                            Consumer<ReportRecordPersistenceService.SourceRow> rowConsumer) {
            this.headerRow = headerRow;
            this.header = header;
            this.rowStarted = rowStarted;
            this.rowConsumer = rowConsumer;
        }

        @Override public void startRow(int rowNum) { row.clear(); }

        @Override public void cell(String cellReference, String formattedValue, XSSFComment comment) {
            int column = cellReference == null ? row.size() : new CellReference(cellReference).getCol();
            if (column >= MAX_COLUMNS) throw new ImportProcessingException("STAGING", "TOO_MANY_COLUMNS", "A worksheet row contains too many columns.");
            while (row.size() <= column) row.add("");
            if (dates.date!=null && column<header.columns().size() && "Due date (UTC)".equals(header.columns().get(column))) {
                String iso=excelDate(dates.date,use1904);
                if(iso!=null) formattedValue=iso;
            }
            dates.date=null;
            row.set(column, formattedValue == null ? "" : formattedValue);
        }

        @Override public void endRow(int rowNum) {
            checkRows(++rowsRead);
            if (rowNum > headerRow) emitRow(row, rowNum + 1, header, rowStarted, rowConsumer);
        }
    }

    private static final class StopSheetScan extends RuntimeException { }

    private final class XlsEventCollector implements HSSFListener {
        private final ReportType sectionId;
        private final int targetSheet;
        private final int headerRow;
        private final Header header;
        private final Runnable rowStarted;
        private final Consumer<ReportRecordPersistenceService.SourceRow> rowConsumer;
        private final List<SheetHeader> headers = new ArrayList<>();
        private FormatTrackingHSSFListener formatting;
        private SSTRecord sharedStrings;
        private boolean use1904;
        private int sheetIndex = -1;
        private int currentRowNumber = -1;
        private long rowsRead;
        private List<String> currentRow = new ArrayList<>();
        private int pendingFormulaRow = -1;
        private int pendingFormulaColumn = -1;

        private XlsEventCollector(ReportType sectionId, int targetSheet, int headerRow, Header header,
                                  Runnable rowStarted, Consumer<ReportRecordPersistenceService.SourceRow> rowConsumer) {
            this.sectionId = sectionId;
            this.targetSheet = targetSheet;
            this.headerRow = headerRow;
            this.header = header;
            this.rowStarted = rowStarted;
            this.rowConsumer = rowConsumer;
        }

        private void setFormatting(FormatTrackingHSSFListener formatting) { this.formatting = formatting; }

        @Override
        public void processRecord(org.apache.poi.hssf.record.Record record) {
            if(record instanceof DateWindow1904Record window) use1904=window.getWindowing()==1;
            if (record instanceof SSTRecord sst) {
                sharedStrings = sst;
                return;
            }
            if (record instanceof BOFRecord bof && bof.getType() == BOFRecord.TYPE_WORKSHEET) {
                finishRow();
                sheetIndex++;
                return;
            }
            if (record instanceof LastCellOfRowDummyRecord last) {
                if (last.getRow() == currentRowNumber) finishRow();
                return;
            }
            if (record instanceof MissingCellDummyRecord missing) {
                ensureCell(missing.getRow(), missing.getColumn(), "");
                return;
            }
            if (record instanceof LabelSSTRecord labelSst) {
                put(labelSst, sharedStrings == null ? "" : sharedStrings.getString(labelSst.getSSTIndex()).getString());
            } else if (record instanceof LabelRecord label) {
                put(label.getRow(), label.getColumn(), label.getValue());
            } else if (record instanceof NumberRecord number) {
                put(number, formatting.formatNumberDateCell(number));
            } else if (record instanceof RKRecord rk) {
                put(rk, formatting.formatNumberDateCell(rk));
            } else if (record instanceof BoolErrRecord boolErr) {
                String value = boolErr.isBoolean() ? Boolean.toString(boolErr.getBooleanValue())
                        : FormulaError.forInt(boolErr.getErrorValue()).getString();
                put(boolErr.getRow(), boolErr.getColumn(), value);
            } else if (record instanceof FormulaRecord formula) {
                switch (formula.getCachedResultTypeEnum()) {
                    case STRING -> { pendingFormulaRow = formula.getRow(); pendingFormulaColumn = formula.getColumn(); }
                    case BOOLEAN -> put(formula.getRow(), formula.getColumn(), Boolean.toString(formula.getCachedBooleanValue()));
                    case ERROR -> put(formula.getRow(), formula.getColumn(), FormulaError.forInt(formula.getCachedErrorValue()).getString());
                    case BLANK -> put(formula.getRow(), formula.getColumn(), "");
                    default -> put(formula, formatting.formatNumberDateCell(formula));
                }
            } else if (record instanceof StringRecord string && pendingFormulaRow >= 0) {
                put(pendingFormulaRow, pendingFormulaColumn, string.getString());
                pendingFormulaRow = -1;
                pendingFormulaColumn = -1;
            } else if (record instanceof MulRKRecord multiple) {
                for (int index = 0; index < multiple.getNumColumns(); index++) {
                    NumberRecord cell = new NumberRecord();
                    cell.setRow(multiple.getRow());
                    cell.setColumn((short)(multiple.getFirstColumn() + index));
                    cell.setXFIndex(multiple.getXFAt(index));
                    cell.setValue(multiple.getRKNumberAt(index));
                    put(cell, formatting.formatNumberDateCell(cell));
                }
            } else if (record instanceof MulBlankRecord multipleBlank) {
                for (int index = 0; index < multipleBlank.getNumColumns(); index++) {
                    put(multipleBlank.getRow(), multipleBlank.getFirstColumn() + index, "");
                }
            } else if (record instanceof EOFRecord) {
                finishRow();
            }
        }

        private void put(CellValueRecordInterface cell, String value) {
            int col=cell.getColumn();
            if(header!=null && sectionId!=ReportType.appsec_findings_pt && col<header.columns().size()
                    && "Due date (UTC)".equals(header.columns().get(col))
                    && (cell instanceof NumberRecord || cell instanceof RKRecord || cell instanceof FormulaRecord)
                    && org.apache.poi.ss.usermodel.DateUtil.isADateFormat(formatting.getFormatIndex(cell),formatting.getFormatString(cell))) {
                double serial=cell instanceof NumberRecord n ? n.getValue()
                        : cell instanceof RKRecord rk ? rk.getRKNumber() : ((FormulaRecord)cell).getValue();
                String iso=excelDate(serial,use1904);
                if(iso!=null) value=iso;
            }
            put(cell.getRow(), cell.getColumn(), value);
        }

        private void put(int row, int column, String value) { ensureCell(row, column, value); }

        private void ensureCell(int row, int column, String value) {
            if (column < 0 || column >= MAX_COLUMNS) {
                throw new ImportProcessingException("STAGING", "TOO_MANY_COLUMNS", "A worksheet row contains too many columns.");
            }
            if (currentRowNumber >= 0 && currentRowNumber != row) finishRow();
            currentRowNumber = row;
            while (currentRow.size() <= column) currentRow.add("");
            currentRow.set(column, value == null ? "" : value);
        }

        private void finishRow() {
            if (currentRowNumber < 0) return;
            checkRows(++rowsRead);
            if (!currentRow.isEmpty()) {
                if (targetSheet < 0) {
                    if (currentRowNumber < HEADER_SCAN_LIMIT && containsIdentityHeader(sectionId, currentRow)) {
                        headers.add(new SheetHeader(sheetIndex, currentRowNumber, List.copyOf(currentRow)));
                    }
                } else if (sheetIndex == targetSheet && currentRowNumber > headerRow) {
                    emitRow(currentRow, currentRowNumber + 1, header, rowStarted, rowConsumer);
                }
            }
            currentRowNumber = -1;
            currentRow = new ArrayList<>();
        }

        private void finish() { finishRow(); }
    }
}

