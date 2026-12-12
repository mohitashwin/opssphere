package com.opssphere.auth;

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

    public AuthService(
            AuthenticationManager authenticationManager,
            JwtService jwtService,
            RefreshTokenService refreshTokenService,
            UserRepository userRepository,
            LoginRateLimiter rateLimiter) {
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.userRepository = userRepository;
        this.rateLimiter = rateLimiter;
    }

    @Transactional
    public AuthResult login(LoginRequest request, String clientIp) {
        String email = request.email().trim().toLowerCase();
        String rateKey = email + "|" + clientIp;
        rateLimiter.check(rateKey, Instant.now());
        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, request.password()));
        } catch (AuthenticationException e) {
            rateLimiter.recordFailure(rateKey, Instant.now());
            throw e;
        }
        rateLimiter.recordSuccess(rateKey);

        User user = userRepository.findByEmail(email).orElseThrow();
        user.setLastLoginAt(Instant.now());
        userRepository.save(user);
        return buildResult(user);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public AuthResult refresh(String presentedToken) {
        RefreshTokenService.Rotation rotation = refreshTokenService.rotate(presentedToken);
        return buildResult(rotation.user());
    }

    public void logout(String presentedToken) {
        refreshTokenService.revoke(presentedToken);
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
