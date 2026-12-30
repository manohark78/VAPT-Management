package com.company.vapt.enrichment.service;

import java.util.Locale;

/**
 * Implements Hostname Normalization and Matching per Section 4 of the VAPT specification.
 */
public final class HostnameMatcher {

    private HostnameMatcher() { }

    /**
     * Normalizes a hostname per Section 4.2:
     * 1. Trim leading and trailing whitespace.
     * 2. Convert the value to lowercase for case-insensitive matching.
     * 3. Remove trailing DNS dot, if present (e.g. server01.company.com. -> server01.company.com).
     */
    public static String normalize(String value) {
        if (value == null || value.isBlank()) return null;
        String candidate = value.trim();
        while (candidate.endsWith(".")) {
            candidate = candidate.substring(0, candidate.length() - 1).trim();
        }
        return candidate.toLowerCase(Locale.ROOT);
    }

    public static boolean isFqdn(String normalized) {
        return normalized != null && normalized.contains(".");
    }

    public static boolean isShortHostname(String normalized) {
        return normalized != null && !normalized.contains(".");
    }

    public static String firstLabel(String fqdn) {
        if (fqdn == null || !fqdn.contains(".")) return fqdn;
        return fqdn.split("\\.", -1)[0];
    }
}

