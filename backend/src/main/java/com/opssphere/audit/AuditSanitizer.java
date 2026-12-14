package com.opssphere.audit;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Defensive sanitization so a careless publisher can never persist a
 * credential: redacts password/token/secret values and enforces column
 * limits. Applied on every write, not trusted to callers alone.
 */
final class AuditSanitizer {

    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i)\\b(password|passwd|token|secret|authorization|api[-_]?key)\\b\\s*[:=]\\s*\\S+");
    private static final int MAX_DETAILS = 2000;
    private static final int MAX_ACTION = 50;

    private AuditSanitizer() {
    }

    static String sanitizeDetails(String details) {
        if (details == null) {
            return null;
        }
        String redacted = SENSITIVE.matcher(details).replaceAll("$1=[redacted]");
        return redacted.length() > MAX_DETAILS ? redacted.substring(0, MAX_DETAILS) : redacted;
    }

    static String sanitizeAction(String action) {
        if (action == null) {
            return "UNKNOWN";
        }
        String normalized = action.trim().toUpperCase(Locale.ROOT);
        return normalized.length() > MAX_ACTION ? normalized.substring(0, MAX_ACTION) : normalized;
    }
}
