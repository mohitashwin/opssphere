package com.opssphere.auth.dto;

import java.util.Set;

public record UserSummary(
        long id,
        String email,
        String firstName,
        String lastName,
        Set<String> roles) {
}
