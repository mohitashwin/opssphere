package com.opssphere.incident.dto;

import com.opssphere.incident.IncidentPriority;
import jakarta.validation.constraints.Size;

/**
 * Permitted update fields only — reporter, assignee, status, SLA fields and
 * ticket number are NOT accepted (mass-assignment prevention).
 */
public record UpdateIncidentRequest(
        @Size(max = 200, message = "title must be at most 200 characters")
        String title,
        @Size(max = 5000, message = "description must be at most 5000 characters")
        String description,
        IncidentPriority priority,
        Long categoryId,
        Long expectedVersion) {
}
