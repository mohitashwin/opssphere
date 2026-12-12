package com.opssphere.user.dto;

import java.time.Instant;
import java.util.Set;

public record UserResponse(
        long id,
        String email,
        String firstName,
        String lastName,
        boolean enabled,
        Set<String> roles,
        Instant lastLoginAt,
        Instant createdAt) {
}
