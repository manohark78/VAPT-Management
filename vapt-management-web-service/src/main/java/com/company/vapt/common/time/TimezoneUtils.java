package com.company.vapt.common.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Formatting helpers for application-generated audit and workflow timestamps. */
public final class TimezoneUtils {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'IST'").withZone(IST);
    private TimezoneUtils() { }

    public static String convertUtcToIst(Instant utc) { return utc == null ? null : FORMAT.format(utc); }
    public static String formatApplicationTimestamp(Instant instant) { return convertUtcToIst(instant); }
    public static LocalDate currentDate() { return LocalDate.now(IST); }
}
