package com.opssphere.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Resolves the real client IP for rate limiting / audit.
 * X-Forwarded-For is trusted ONLY when opssphere.trust-proxy=true (the app
 * must sit behind a proxy that overwrites the header in that case).
 * Default false: getRemoteAddr() only — spoofed headers cannot bypass limits.
 */
@Component
public class ClientAddressResolver {

    private final boolean trustProxy;

    public ClientAddressResolver(@Value("${opssphere.trust-proxy:false}") boolean trustProxy) {
        this.trustProxy = trustProxy;
    }

    public String resolve(HttpServletRequest request) {
        if (trustProxy) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
        }
        return request.getRemoteAddr();
    }
}
