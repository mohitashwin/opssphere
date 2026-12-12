package com.opssphere.user.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record UpdateRolesRequest(
        @NotEmpty(message = "at least one role is required")
        List<String> roles) {
}
