package com.synapsecalyx.sentrax.util;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Synchronizer-token CSRF protection helper backed by {@link SecureRandom}
 * and constant-time comparison.
 */
public final class CsrfUtil {

    public static final String TOKEN_PARAM = "_csrf";
    public static final String TOKEN_HEADER = "X-CSRF-Token";
    public static final String SESSION_ATTR = "sentrax.csrf.token";

    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private CsrfUtil() {
    }

    /**
     * Returns the current session's CSRF token, generating and storing one if absent.
     */
    public static String getOrCreateToken(HttpSession session) {
        if (session == null) {
            throw new IllegalArgumentException("HttpSession must not be null.");
        }
        Object existing = session.getAttribute(SESSION_ATTR);
        if (existing instanceof String && !((String) existing).isEmpty()) {
            return (String) existing;
        }
        return rotateToken(session);
    }

    /**
     * Generates a fresh CSRF token and binds it to {@code session}.
     * Called on initial token creation and upon authentication to prevent fixation.
     */
    public static String rotateToken(HttpSession session) {
        if (session == null) {
            throw new IllegalArgumentException("HttpSession must not be null.");
        }
        byte[] bytes = new byte[TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        session.setAttribute(SESSION_ATTR, token);
        return token;
    }

    /**
     * Convenience accessor for JSPs: reads the request attribute populated by
     * {@code CsrfFilter} or falls back to the current session token.
     */
    public static String getToken(HttpServletRequest req) {
        Object attr = req.getAttribute(TOKEN_PARAM);
        if (attr instanceof String && !((String) attr).isEmpty()) {
            return (String) attr;
        }
        HttpSession session = req.getSession(true);
        String token = getOrCreateToken(session);
        req.setAttribute(TOKEN_PARAM, token);
        return token;
    }

    /**
     * Validates the submitted CSRF token (parameter {@code _csrf} or header
     * {@code X-CSRF-Token}) against the session token in constant time.
     */
    public static boolean isValidToken(HttpServletRequest req) {
        HttpSession session = req.getSession(false);
        if (session == null) {
            return false;
        }
        Object expectedObj = session.getAttribute(SESSION_ATTR);
        if (!(expectedObj instanceof String)) {
            return false;
        }
        String expected = (String) expectedObj;
        String actual = req.getParameter(TOKEN_PARAM);
        if (actual == null || actual.isBlank()) {
            actual = req.getHeader(TOKEN_HEADER);
        }
        if (expected.isEmpty() || actual == null || actual.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }
}
