package com.ecommerce.project.security.redis;


import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
public class LoginAttemptService {

    private static final int MAX_ATTEMPTS = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    private static final String KEY_PREFIX = "login_attempts:";

    private final StringRedisTemplate redisTemplate;
    private final Counter failedLogins;

    public LoginAttemptService(StringRedisTemplate redisTemplate, MeterRegistry meterRegistry) {
        this.redisTemplate = redisTemplate;
        this.failedLogins = meterRegistry.counter("security.failed.logins", "step", "password");
    }

    public boolean isLocked(String username) {
        String key = KEY_PREFIX + username;
        String attempts = redisTemplate.opsForValue().get(key);
        if (attempts == null) {
            return false;
        }
        return Integer.parseInt(attempts) >= MAX_ATTEMPTS;
    }

    public void recordFailedAttempt(String username) {
        failedLogins.increment();
        String key = KEY_PREFIX + username;
        Long attempts = redisTemplate.opsForValue().increment(key);
        if (attempts != null && attempts == 1) {
            redisTemplate.expire(key, LOCK_DURATION);
        }
    }

    /**
     * A sign-in refused because the account is locked. It does not extend the
     * lock, but it counts for the brute-force alert: without it an attack goes
     * quiet in the metrics after the fifth guess, exactly while it continues.
     */
    public void recordBlockedAttempt() {
        failedLogins.increment();
    }

    public void resetAttempts(String username) {
        redisTemplate.delete(KEY_PREFIX + username);
    }

    public void unlockUser(String username) {
        redisTemplate.delete(KEY_PREFIX + username);
    }

    public int getRemainingAttempts(String username) {
        String key = KEY_PREFIX + username;
        String attempts = redisTemplate.opsForValue().get(key);
        if (attempts == null) {
            return MAX_ATTEMPTS;
        }
        return Math.max(MAX_ATTEMPTS - Integer.parseInt(attempts), 0);
    }

    public long getLockTimeRemaining(String username) {
        String key = KEY_PREFIX + username;
        Long ttl = redisTemplate.getExpire(key);
        if (ttl == null || ttl < 0) {
            return 0;
        }
        return ttl;
    }
}