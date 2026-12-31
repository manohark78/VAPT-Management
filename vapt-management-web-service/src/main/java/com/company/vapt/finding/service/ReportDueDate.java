package com.company.vapt.finding.service;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.Locale;

/** Scanner deadline, independent of any remediation date entered by an owner. */
final class ReportDueDate {
    private ReportDueDate() {}

    private static final DateTimeFormatter UTC = new DateTimeFormatterBuilder()
            .parseCaseInsensitive().appendPattern("uuuu-M-d")
            .optionalStart().appendLiteral('T').appendPattern("H:mm[:ss]")
            .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
            .optionalStart().appendOffsetId().optionalEnd().optionalEnd()
            .toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);

    static Instant parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.strip();
        if (value.endsWith(" UTC")) value = value.substring(0,value.length()-4).strip();
        try {
            var parsed = UTC.parse(value.replace(' ', 'T').replace('/', '-'));
            LocalDate day = LocalDate.from(parsed);
            if (!parsed.isSupported(ChronoField.HOUR_OF_DAY))
                return day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusNanos(1000);
            ZoneOffset offset = parsed.isSupported(ChronoField.OFFSET_SECONDS)
                    ? ZoneOffset.from(parsed) : ZoneOffset.UTC;
            return LocalDateTime.from(parsed).toInstant(offset);
        } catch (DateTimeParseException invalid) {
            // Preserve the source text in Data and Excel without inventing an SLA timestamp.
            return null;
        }
    }
}
