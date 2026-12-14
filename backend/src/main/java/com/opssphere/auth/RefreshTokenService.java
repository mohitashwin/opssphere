package com.opssphere.auth;

import com.opssphere.common.exception.ApiException;
import com.opssphere.user.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

/**
 * Opaque refresh tokens: random 256-bit value sent only via HttpOnly cookie,
 * stored SHA-256 hashed, rotated on every refresh.
 */
@Service
public class RefreshTokenService {

    static final String COOKIE_NAME = "opssphere_refresh";

    private final RefreshTokenRepository repository;
    private final Duration refreshTtl;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(
            RefreshTokenRepository repository,
            @Value("${opssphere.jwt.refresh-ttl-days:7}") long refreshTtlDays) {
        this.repository = repository;
        this.refreshTtl = Duration.of(refreshTtlDays, ChronoUnit.DAYS);
    }

    Duration refreshTtl() {
        return refreshTtl;
    }

    /** Result of a successful rotation. */
    public record Rotation(String newToken, User user) {
    }

    /**
     * noRollbackFor(ApiException): token revocations triggered by reuse /
     * expiry / disabled accounts must commit even though we respond 401/403.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public Rotation rotate(String presentedToken) {
        RefreshToken token = findByHash(presentedToken);
        Instant now = Instant.now();
        if (token.isRevoked()) {
            repository.revokeAllForUser(token.getUser().getId(), now);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSE",
                    "Refresh token reuse detected; all sessions revoked");
        }
        if (token.isExpired(now)) {
            token.revoke(now);
            repository.save(token);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "EXPIRED_REFRESH_TOKEN", "Refresh token expired");
        }
        User user = token.getUser();
        if (!user.isEnabled()) {
            repository.revokeAllForUser(user.getId(), now);
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "Account is disabled");
        }
        token.revoke(now);
        repository.save(token);
        return new Rotation(issue(user), user);
    }

    /** Logout: revoke the presented token if present (idempotent). */
    @Transactional
    /** Revokes the presented token; returns the owning user, or null if unknown. */
    public User revoke(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) {
            return null;
        }
        return repository.findByTokenHash(sha256(presentedToken))
                .map(t -> {
                    t.revoke(Instant.now());
                    return t.getUser();
                })
                .orElse(null);
    }

    @Transactional
    public String issue(User user) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repository.save(new RefreshToken(user, sha256(token), Instant.now().plus(refreshTtl)));
        return token;
    }

    private RefreshToken findByHash(String presentedToken) {
        if (presentedToken == null || presentedToken.isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Refresh token missing");
        }
        return repository.findByTokenHash(sha256(presentedToken))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN",
                        "Refresh token invalid"));
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
