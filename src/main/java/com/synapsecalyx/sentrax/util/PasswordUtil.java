package com.synapsecalyx.sentrax.util;

import org.mindrot.jbcrypt.BCrypt;

/**
 * BCrypt password hashing helper with automatic per-user random salt
 * and configurable work factor.
 */
public final class PasswordUtil {

    private static final int DEFAULT_LOG_ROUNDS = 12;

    private PasswordUtil() {
    }

    /**
     * Hashes {@code rawPassword} using BCrypt with a newly generated salt.
     */
    public static String hash(String rawPassword) {
        return hash(rawPassword, DEFAULT_LOG_ROUNDS);
    }

    /**
     * Hashes {@code rawPassword} using BCrypt with the specified cost factor.
     */
    public static String hash(String rawPassword, int logRounds) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new IllegalArgumentException("Password must not be null or empty.");
        }
        return BCrypt.hashpw(rawPassword, BCrypt.gensalt(logRounds));
    }

    /**
     * Constant-time verification of {@code rawPassword} against a stored BCrypt hash.
     * Returns {@code false} for null, empty, or malformed hashes.
     */
    public static boolean matches(String rawPassword, String storedHash) {
        if (rawPassword == null || rawPassword.isEmpty()
                || storedHash == null || storedHash.isEmpty()) {
            return false;
        }
        if (!storedHash.startsWith("$2a$") && !storedHash.startsWith("$2b$") && !storedHash.startsWith("$2y$")) {
            return false;
        }
        try {
            return BCrypt.checkpw(rawPassword, storedHash);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
