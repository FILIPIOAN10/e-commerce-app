package com.ecommerce.project.security.redis;

import com.ecommerce.project.security.jwt.JwtUtils;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class TokenBlacklistService {

    private final StringRedisTemplate redisTemplate;
    private static final String KEY_PREFIX = "blacklist:";
    private static final String USER_CUTOFF_PREFIX = "tokens_valid_from:";

    private final JwtUtils jwtUtils;

    @Value("${spring.app.jwtExpirationMs}")
    private long jwtExpirationMs;

    public void blacklistToken(String token, Claims claims) {
        long now = System.currentTimeMillis();
        long expiration = claims.getExpiration().getTime();
        long ttlSeconds = (expiration - now) / 1000;

        if (ttlSeconds > 0) {
            redisTemplate.opsForValue().set(
                    KEY_PREFIX + token,
                    "revoked",
                    Duration.ofSeconds(ttlSeconds)
            );
        }
    }

    public boolean isBlacklisted(String token) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + token)) || isOlderThanUserCutoff(token);
    }

    /**
     * Refuses every token this user holds right now, without knowing any of them.
     * Dropping the refresh tokens is not enough on its own: an access token is
     * never looked up, so a stolen one kept working until it expired.
     *
     * <p>A JWT is dated in whole seconds, so a token issued in the same second as
     * the cutoff is still accepted. That is what lets the caller hand the current
     * device a fresh one straight away.
     */
    public void revokeAllIssuedUntilNow(String username) {
        long longestLife = Math.max(jwtExpirationMs, JwtUtils.TWO_FACTOR_TOKEN_EXPIRATION_MS);
        redisTemplate.opsForValue().set(
                USER_CUTOFF_PREFIX + username,
                String.valueOf(Instant.now().getEpochSecond()),
                Duration.ofMillis(longestLife)
        );
    }

    private boolean isOlderThanUserCutoff(String token) {
        Claims claims = jwtUtils.parseClaims(token);
        String cutoff = redisTemplate.opsForValue().get(USER_CUTOFF_PREFIX + claims.getSubject());
        return cutoff != null && claims.getIssuedAt().toInstant().getEpochSecond() < Long.parseLong(cutoff);
    }
}
