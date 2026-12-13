package com.opssphere.incident.dto;

import com.opssphere.incident.IncidentPriority;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateIncidentRequest(
        @NotBlank(message = "title is required")
        @Size(max = 200, message = "title must be at most 200 characters")
        String title,
        @NotBlank(message = "description is required")
        @Size(max = 5000, message = "description must be at most 5000 characters")
        String description,
        @NotNull(message = "priority is required")
        IncidentPriority priority,
        @NotNull(message = "categoryId is required")
        Long categoryId) {
}
