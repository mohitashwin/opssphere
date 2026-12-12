package com.opssphere.auth.dto;

import java.time.Instant;
import java.util.Set;

public record MeResponse(
        long id,
        String email,
        String firstName,
        String lastName,
        boolean enabled,
        Set<String> roles,
        Instant lastLoginAt) {
}
