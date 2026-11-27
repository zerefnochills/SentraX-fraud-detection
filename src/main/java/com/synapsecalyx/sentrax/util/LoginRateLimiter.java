package com.synapsecalyx.sentrax.util;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory failed-login rate limiter that temporarily locks out a
 * username/source key after consecutive failed authentication attempts.
 */
public class LoginRateLimiter {

    public static final int DEFAULT_MAX_ATTEMPTS = 5;
    public static final Duration DEFAULT_LOCKOUT_DURATION = Duration.ofMinutes(5);

    private final int maxAttempts;
    private final Duration lockoutDuration;
    private final Clock clock;
    private final Map<String, AttemptRecord> attempts = new ConcurrentHashMap<>();

    public LoginRateLimiter() {
        this(DEFAULT_MAX_ATTEMPTS, DEFAULT_LOCKOUT_DURATION, Clock.systemUTC());
    }

    public LoginRateLimiter(int maxAttempts, Duration lockoutDuration, Clock clock) {
        this.maxAttempts = maxAttempts;
        this.lockoutDuration = lockoutDuration;
        this.clock = clock;
    }

    public boolean isBlocked(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        AttemptRecord record = attempts.get(normalize(key));
        if (record == null || record.lockedUntil == null) {
            return false;
        }
        Instant now = clock.instant();
        if (now.isBefore(record.lockedUntil)) {
            return true;
        }
        attempts.remove(normalize(key), record);
        return false;
    }

    public void recordFailure(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        String normalized = normalize(key);
        Instant now = clock.instant();
        attempts.compute(normalized, (k, existing) -> {
            if (existing == null || (existing.lockedUntil != null && !now.isBefore(existing.lockedUntil))) {
                int count = 1;
                Instant lock = count >= maxAttempts ? now.plus(lockoutDuration) : null;
                return new AttemptRecord(count, lock);
            }
            int nextCount = existing.failures + 1;
            Instant lock = nextCount >= maxAttempts ? now.plus(lockoutDuration) : null;
            return new AttemptRecord(nextCount, lock);
        });
    }

    public void recordSuccess(String key) {
        if (key != null && !key.isBlank()) {
            attempts.remove(normalize(key));
        }
    }

    private String normalize(String key) {
        return key.trim().toLowerCase();
    }

    private static final class AttemptRecord {
        private final int failures;
        private final Instant lockedUntil;

        private AttemptRecord(int failures, Instant lockedUntil) {
            this.failures = failures;
            this.lockedUntil = lockedUntil;
        }
    }
}
