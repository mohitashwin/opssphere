package com.opssphere.auth;

import com.opssphere.audit.AuditActions;
import com.opssphere.audit.AuditService;
import com.opssphere.audit.event.AuditEvent;
import com.opssphere.auth.dto.AuthResponse;
import com.opssphere.auth.dto.LoginRequest;
import com.opssphere.auth.dto.MeResponse;
import com.opssphere.auth.dto.UserSummary;
import com.opssphere.common.exception.ApiException;
import com.opssphere.security.JwtService;
import com.opssphere.security.LoginRateLimiter;
import com.opssphere.security.UserPrincipal;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.stream.Collectors;

@Service
public class AuthService {

    /** API response plus the plaintext refresh token for the cookie. */
    public record AuthResult(AuthResponse response, String refreshToken) {
    }

    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final UserRepository userRepository;
    private final LoginRateLimiter rateLimiter;
    private final AuditService auditService;
    private final io.micrometer.core.instrument.MeterRegistry meterRegistry;

    public AuthService(
            AuthenticationManager authenticationManager,
            JwtService jwtService,
            RefreshTokenService refreshTokenService,
            UserRepository userRepository,
            LoginRateLimiter rateLimiter,
            AuditService auditService,
            io.micrometer.core.instrument.MeterRegistry meterRegistry) {
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.userRepository = userRepository;
        this.rateLimiter = rateLimiter;
        this.auditService = auditService;
        this.meterRegistry = meterRegistry;
    }

    @Transactional
    public AuthResult login(LoginRequest request, String clientIp) {
        String email = request.email().trim().toLowerCase();
        String rateKey = email + "|" + clientIp;
        try {
            rateLimiter.check(rateKey, Instant.now());
        } catch (ApiException e) {
            meterRegistry.counter("opssphere.auth.login.failures", "reason", "rate_limited").increment();
            throw e;
        }
        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, request.password()));
        } catch (AuthenticationException e) {
            rateLimiter.recordFailure(rateKey, Instant.now());
            meterRegistry.counter("opssphere.auth.login.failures",
                    "reason", e.getClass().getSimpleName()).increment();
            // The login transaction rolls back with this exception, so the
            // failure audit must commit independently or it would be lost.
            auditService.recordIndependent(new AuditEvent(
                    null, AuditActions.LOGIN_FAILURE, "USER", null,
                    "Failed login attempt for " + email, clientIp));
            throw e;
        }
        rateLimiter.recordSuccess(rateKey);

        User user = userRepository.findByEmail(email).orElseThrow();
        user.setLastLoginAt(Instant.now());
        userRepository.save(user);
        auditService.record(new AuditEvent(
                user.getId(), AuditActions.LOGIN_SUCCESS, "USER", user.getId(),
                "Successful login for " + email, clientIp));
        return buildResult(user);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthResult refresh(String presentedToken) {
        RefreshTokenService.Rotation rotation = refreshTokenService.rotate(presentedToken);
        return buildResult(rotation.user());
    }

    @Transactional
    public void logout(String presentedToken, String clientIp) {
        User user = refreshTokenService.revoke(presentedToken);
        auditService.record(new AuditEvent(
                user != null ? user.getId() : null,
                AuditActions.LOGOUT,
                "USER",
                user != null ? user.getId() : null,
                user != null ? "Session revoked for " + user.getEmail() : "Logout without session token",
                clientIp));
    }

    public MeResponse me(Jwt jwt) {
        long id;
        try {
            id = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "Invalid token subject");
        }
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_TOKEN", "User not found"));
        if (!user.isEnabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "Account is disabled");
        }
        return new MeResponse(
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.isEnabled(),
                user.getRoles().stream().map(r -> r.getName()).collect(Collectors.toUnmodifiableSet()),
                user.getLastLoginAt());
    }

    private AuthResult buildResult(User user) {
        UserPrincipal principal = UserPrincipal.from(user);
        String accessToken = jwtService.createAccessToken(principal);
        String refreshToken = refreshTokenService.issue(user);
        AuthResponse response = new AuthResponse(
                accessToken,
                jwtService.accessTtl().toSeconds(),
                new UserSummary(
                        user.getId(),
                        user.getEmail(),
                        user.getFirstName(),
                        user.getLastName(),
                        principal.roles()));
        return new AuthResult(response, refreshToken);
    }
}
