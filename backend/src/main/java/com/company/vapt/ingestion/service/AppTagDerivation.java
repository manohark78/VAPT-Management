package com.company.vapt.ingestion.service;

import java.util.Arrays;
import java.util.Locale;

/**
 * Derives AppTags/findings name from Display name per Section 8 of the VAPT specification.
 */
public final class AppTagDerivation {

    private AppTagDerivation() { }

    public static String derive(String displayName) {
        if (displayName == null || displayName.isBlank()) {
            return "Others";
        }
        String s = displayName.trim();
        // 1. If Display name does not contain ":", return the text before the third space (first 3 words, where available).
        if (!s.contains(":")) {
            return textBeforeThirdSpace(s);
        }
        // 2. Otherwise, if the value starts with "CVE-", return the text after ":" up to the third space (first 3 words, where available).
        String search = s.toLowerCase(Locale.ROOT);
        if (search.startsWith("cve-")) {
            int colonIndex = s.indexOf(':');
            String afterColon = s.substring(colonIndex + 1).trim();
            return textBeforeThirdSpace(afterColon);
        }
        // 3. Otherwise, if the value contains "Microsoft CVE-", return "Microsoft".
        if (search.contains("microsoft cve-")) {
            return "Microsoft";
        }
        // 4. Otherwise, if the value contains "CVE", return the text before ":".
        if (search.contains("cve")) {
            int colonIndex = s.indexOf(':');
            return s.substring(0, colonIndex).trim();
        }
        // 5. Otherwise, return "Others".
        return "Others";
    }

    private static String textBeforeThirdSpace(String text) {
        if (text == null || text.isBlank()) {
            return "Others";
        }
        String[] words = text.trim().split("\\s+");
        int count = Math.min(3, words.length);
        String result = String.join(" ", Arrays.copyOf(words, count)).trim();
        return result.isEmpty() ? "Others" : result;
    }
}

