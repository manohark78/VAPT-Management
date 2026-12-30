package com.company.vapt.workbook;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Shared content detection, header normalization and cell semantics for report and CMDB workbook streams. */
public final class WorkbookReader {
    private WorkbookReader() { }

    /** Detects CSV/XLS/XLSX from bytes, never from a filename suffix. */
    public static String detectFormat(Path path) {
        try (InputStream input = new BufferedInputStream(Files.newInputStream(path))) {
            byte[] prefix = input.readNBytes(8);
            if (prefix.length >= 4 && prefix[0] == 'P' && prefix[1] == 'K' && prefix[2] == 3 && prefix[3] == 4) return ".xlsx";
            if (prefix.length >= 8 && (prefix[0] & 0xff) == 0xd0 && (prefix[1] & 0xff) == 0xcf
                    && (prefix[2] & 0xff) == 0x11 && (prefix[3] & 0xff) == 0xe0) return ".xls";
            if (prefix.length > 0 && Arrays.stream(unsigned(prefix)).noneMatch(b -> b == 0)) return ".csv";
            throw new IllegalArgumentException("Unsupported workbook content; expected CSV, XLS, or XLSX");
        } catch (IOException failure) {
            throw new IllegalArgumentException("Could not read workbook content", failure);
        }
    }

    public static String normalizeHeader(String value) {
        return value == null ? "" : value.replace("\uFEFF", "").trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Empty and whitespace-only cells become null; all other source text (including literal NA) is retained. */
    public static String cellValue(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public static boolean isBlankRow(List<String> values) {
        return values == null || values.stream().allMatch(value -> value == null || value.isBlank());
    }

    public static boolean isFooterRow(List<String> values) {
        return values != null && values.stream().filter(value -> value != null && !value.isBlank())
                .map(String::trim).map(value -> value.toLowerCase(Locale.ROOT))
                .anyMatch(value -> value.equals("total") || value.equals("grand total")
                        || value.startsWith("total ") || value.startsWith("subtotal"));
    }

    private static int[] unsigned(byte[] bytes) {
        int[] values = new int[bytes.length];
        for (int i = 0; i < bytes.length; i++) values[i] = bytes[i] & 0xff;
        return values;
    }
}



