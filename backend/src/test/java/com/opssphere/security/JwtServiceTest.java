package com.opssphere.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;

import java.time.Instant;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-0123456789abcdef0123456789";
    private static final String SHORT_SECRET = "too-short";

    private final UserPrincipal principal = new UserPrincipal(
            42L, "user@test.local", "Test", "User", true, Set.of("ENGINEER", "EMPLOYEE"));

    @Test
    void rejectsMissingOrShortSecretAtStartup() {
        assertThrows(IllegalStateException.class, () -> new JwtService("", 15));
        assertThrows(IllegalStateException.class, () -> new JwtService("   ", 15));
        assertThrows(IllegalStateException.class, () -> new JwtService(SHORT_SECRET, 15));
    }

    @Test
    void issuesRoundTrippableTokenWithClaims() {
        JwtService service = new JwtService(SECRET, 15);

        String token = service.createAccessToken(principal);
        Jwt jwt = service.parse(token);

        assertEquals("42", jwt.getSubject());
        assertEquals("user@test.local", jwt.getClaimAsString("email"));
        assertEquals("https://opssphere.local", jwt.getIssuer().toString());
        assertTrue(jwt.getClaimAsStringList("roles").containsAll(Set.of("ENGINEER", "EMPLOYEE")));
        assertNotNull(jwt.getExpiresAt());
        assertTrue(jwt.getExpiresAt().isAfter(Instant.now()));
    }

    @Test
    void rejectsExpiredToken() {
        JwtService service = new JwtService(SECRET, 15);
        String expired = service.createAccessToken(principal, Instant.now().minusSeconds(600));

        assertThrows(JwtException.class, () -> service.parse(expired));
    }

    @Test
    void rejectsTamperedSignature() {
        JwtService service = new JwtService(SECRET, 15);
        String token = service.createAccessToken(principal);
        // tamper mid-token: trailing Base64url chars can encode padding bits
        // that some decoders mask, making last-char tampering undetectable
        int idx = token.length() / 2;
        char original = token.charAt(idx);
        String tampered = token.substring(0, idx) + (original == 'A' ? 'B' : 'A') + token.substring(idx + 1);

        assertThrows(JwtException.class, () -> service.parse(tampered));
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        JwtService service = new JwtService(SECRET, 15);
        JwtService other = new JwtService("another-secret-9876543210abcdef9876543210", 15);

        String foreign = other.createAccessToken(principal);
        assertThrows(JwtException.class, () -> service.parse(foreign));
    }
}
