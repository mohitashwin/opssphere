package com.opssphere.auth.dto;

/**
 * Access token response. The refresh token is never in the body — it is
 * delivered only as an HttpOnly cookie.
 */
public record AuthResponse(
        String accessToken,
        long expiresIn,
        UserSummary user) {
}
