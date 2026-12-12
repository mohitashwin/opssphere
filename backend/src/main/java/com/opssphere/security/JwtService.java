package com.opssphere.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Issues and validates HS256 access tokens (ADR-002).
 * The signing secret is mandatory and comes only from the environment.
 */
@Component
public class JwtService {

    static final String ISSUER = "https://opssphere.local";

    private final NimbusJwtDecoder decoder;
    private final NimbusJwtEncoder encoder;
    private final Duration accessTtl;

    public JwtService(
            @Value("${opssphere.jwt.secret:}") String secret,
            @Value("${opssphere.jwt.access-ttl-minutes:15}") long accessTtlMinutes) {
        if (secret == null || secret.isBlank() || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "OPSSPHERE_JWT_SECRET must be set and at least 32 bytes (generate with: openssl rand -base64 32)");
        }
        SecretKeySpec key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.decoder = NimbusJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.accessTtl = Duration.of(accessTtlMinutes, ChronoUnit.MINUTES);
    }

    public Duration accessTtl() {
        return accessTtl;
    }

    public String createAccessToken(UserPrincipal principal) {
        return createAccessToken(principal, Instant.now().plus(accessTtl));
    }

    /** Overload for tests to mint already-expired tokens. */
    public String createAccessToken(UserPrincipal principal, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(principal.id()))
                .id(UUID.randomUUID().toString())
                .claim("email", principal.email())
                .claim("name", principal.fullName())
                .claim("roles", List.copyOf(principal.roles()))
                .issuedAt(expiresAt.minus(accessTtl))
                .expiresAt(expiresAt)
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    /** Validates signature + expiry; throws JwtException when invalid. */
    public Jwt parse(String token) {
        return decoder.decode(token);
    }

    public UserPrincipal toPrincipal(Jwt jwt) {
        long id = Long.parseLong(jwt.getSubject());
        String email = jwt.getClaimAsString("email");
        String name = jwt.getClaimAsString("name");
        String[] parts = name == null ? new String[] {"", ""} : name.split(" ", 2);
        @SuppressWarnings("unchecked")
        List<String> roles = jwt.getClaimAsStringList("roles") == null
                ? List.of()
                : jwt.getClaimAsStringList("roles");
        return new UserPrincipal(id, email, parts[0], parts.length > 1 ? parts[1] : "", true,
                java.util.Set.copyOf(roles));
    }
}
