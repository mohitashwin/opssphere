package com.opssphere.auth;

import com.opssphere.auth.dto.AuthResponse;
import com.opssphere.auth.dto.LoginRequest;
import com.opssphere.auth.dto.MeResponse;
import com.opssphere.common.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

/**
 * Authentication endpoints. Refresh tokens travel only as HttpOnly cookies and
 * refresh/logout require the X-Requested-With header (custom headers cannot be
 * set cross-site without passing a CORS preflight we deny) — ADR-002.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    static final String REQUESTED_WITH_HEADER = "X-Requested-With";
    static final String REQUESTED_WITH_VALUE = "XMLHttpRequest";

    private final AuthService authService;
    private final boolean cookieSecure;
    private final Duration refreshTtl;
    private final com.opssphere.security.ClientAddressResolver clientAddressResolver;

    public AuthController(
            AuthService authService,
            RefreshTokenService refreshTokenService,
            com.opssphere.security.ClientAddressResolver clientAddressResolver,
            @Value("${opssphere.cookie.secure:false}") boolean cookieSecure) {
        this.authService = authService;
        this.clientAddressResolver = clientAddressResolver;
        this.cookieSecure = cookieSecure;
        this.refreshTtl = refreshTokenService.refreshTtl();
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @Valid @RequestBody LoginRequest request, HttpServletRequest servletRequest) {
        AuthService.AuthResult result = authService.login(request, clientAddressResolver.resolve(servletRequest));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(result.refreshToken(), refreshTtl).toString())
                .body(result.response());
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @CookieValue(name = RefreshTokenService.COOKIE_NAME, required = false) String presentedToken,
            @RequestHeader(name = REQUESTED_WITH_HEADER, required = false) String requestedWith,
            HttpServletRequest servletRequest) {
        requireRequestedWith(requestedWith);
        AuthService.AuthResult result = authService.refresh(presentedToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(result.refreshToken(), refreshTtl).toString())
                .body(result.response());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = RefreshTokenService.COOKIE_NAME, required = false) String presentedToken,
            @RequestHeader(name = REQUESTED_WITH_HEADER, required = false) String requestedWith,
            HttpServletRequest servletRequest) {
        requireRequestedWith(requestedWith);
        authService.logout(presentedToken, clientAddressResolver.resolve(servletRequest));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString())
                .build();
    }

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal Jwt jwt) {
        return authService.me(jwt);
    }

    private void requireRequestedWith(String requestedWith) {
        if (!REQUESTED_WITH_VALUE.equalsIgnoreCase(requestedWith)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CSRF_HEADER_REQUIRED",
                    "Missing or invalid X-Requested-With header");
        }
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(RefreshTokenService.COOKIE_NAME, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path("/api/auth")
                .maxAge(maxAge)
                .build();
    }
}
