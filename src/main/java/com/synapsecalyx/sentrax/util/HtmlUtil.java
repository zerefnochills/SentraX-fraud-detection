package com.synapsecalyx.sentrax.util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * HTML, URL, and CSV output sanitization helpers to prevent XSS in JSP views,
 * broken query parameters, and spreadsheet formula injection in exported CSV reports.
 */
public final class HtmlUtil {

    private HtmlUtil() {
    }

    /**
     * Escapes HTML special characters for safe rendering in JSP element bodies
     * and quoted attribute values. Returns an empty string for {@code null}.
     */
    public static String escape(Object value) {
        if (value == null) {
            return "";
        }
        String text = String.valueOf(value);
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&':
                    out.append("&amp;");
                    break;
                case '<':
                    out.append("&lt;");
                    break;
                case '>':
                    out.append("&gt;");
                    break;
                case '"':
                    out.append("&quot;");
                    break;
                case '\'':
                    out.append("&#x27;");
                    break;
                default:
                    out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Formats a CSV field, neutralizing leading formula trigger characters
     * ({@code =}, {@code +}, {@code -}, {@code @}, tab, carriage return) and quoting properly.
     */
    public static String escapeCsvCell(Object value) {
        if (value == null) {
            return "";
        }
        String text = String.valueOf(value);
        if (!text.isEmpty()) {
            char first = text.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                text = "'" + text;
            }
        }
        boolean needsQuotes = text.indexOf(',') >= 0
                || text.indexOf('"') >= 0
                || text.indexOf('\n') >= 0
                || text.indexOf('\r') >= 0;
        if (!needsQuotes) {
            return text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    /** URL-encodes a query parameter value in UTF-8 (returns empty string for {@code null}). */
    public static String encodeUrlParam(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
