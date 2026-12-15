package com.opssphere.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;

/**
 * Phase 8 monitoring auth: allows Prometheus to scrape
 * {@code /actuator/prometheus} with a Bearer token that is read from a
 * mounted file (docker secret) — never from a committed file or an
 * administrator credential.
 *
 * Behaviour:
 * <ul>
 *   <li>no token file configured ({@code opssphere.actuator.scrape-token-file}
 *       empty) → filter is a no-op and the endpoint stays ADMIN-only;</li>
 *   <li>token file configured → {@code Authorization: Bearer <token>} with a
 *       constant-time match is authenticated as {@code ROLE_ADMIN} scoped to
 *       this request; any other caller still needs a real ADMIN JWT.</li>
 * </ul>
 * A missing/unreadable token file fails startup with a clear error.
 */
@Component
public class ActuatorScrapeTokenFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ActuatorScrapeTokenFilter.class);
    static final String PROMETHEUS_PATH = "/actuator/prometheus";

    private final byte[] expectedToken;

    public ActuatorScrapeTokenFilter(
            @Value("${opssphere.actuator.scrape-token-file:}") String tokenFilePath) {
        if (tokenFilePath == null || tokenFilePath.isBlank()) {
            this.expectedToken = null;
        } else {
            try {
                String token = Files.readString(Path.of(tokenFilePath)).trim();
                if (token.isEmpty()) {
                    throw new IllegalStateException("Scrape token file is empty: " + tokenFilePath);
                }
                this.expectedToken = token.getBytes(StandardCharsets.UTF_8);
                log.info("Prometheus scrape token loaded from {}", tokenFilePath);
            } catch (IOException | RuntimeException ex) {
                throw new IllegalStateException(
                        "Cannot read opssphere.actuator.scrape-token-file '" + tokenFilePath + "'", ex);
            }
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (expectedToken == null || !PROMETHEUS_PATH.equals(request.getRequestURI())) {
            filterChain.doFilter(request, response);
            return;
        }
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            byte[] provided = header.substring(7).getBytes(StandardCharsets.UTF_8);
            if (expectedToken.length == provided.length
                    && MessageDigest.isEqual(expectedToken, provided)) {
                // A JwtAuthenticationToken makes the BearerTokenAuthenticationFilter
                // skip re-parsing (the scrape token is not a JWT) while still
                // satisfying the /actuator/** requiresRole(ADMIN) rule.
                Jwt jwt = Jwt.withTokenValue(header.substring(7))
                        .header("alg", "none")
                        .subject("prometheus")
                        .claim("roles", List.of("ADMIN"))
                        .build();
                SecurityContextHolder.getContext().setAuthentication(
                        new JwtAuthenticationToken(
                                jwt, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
                // Spring Security 7's BearerTokenAuthenticationFilter always
                // re-decodes a present Authorization header — hide the scrape
                // token so it does not attempt a JWT parse of a non-JWT value.
                filterChain.doFilter(new ScrapeTokenRequest(request), response);
                return;
            }
        }
        // Fall through: without a valid scrape token the normal JWT rules
        // (ADMIN) still decide the request.
        filterChain.doFilter(request, response);
    }

    /** Masks {@code Authorization} for downstream filters. */
    private static final class ScrapeTokenRequest extends jakarta.servlet.http.HttpServletRequestWrapper {
        private ScrapeTokenRequest(jakarta.servlet.http.HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            if ("Authorization".equalsIgnoreCase(name)) {
                return null;
            }
            return super.getHeader(name);
        }

        @Override
        public java.util.Enumeration<String> getHeaders(String name) {
            if ("Authorization".equalsIgnoreCase(name)) {
                return java.util.Collections.emptyEnumeration();
            }
            return super.getHeaders(name);
        }

        @Override
        public java.util.Enumeration<String> getHeaderNames() {
            return java.util.Collections.emptyEnumeration();
        }
    }
}
