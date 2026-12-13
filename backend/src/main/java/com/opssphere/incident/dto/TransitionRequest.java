package com.opssphere.incident.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Status transition request. to = one of the five statuses (strict uppercase).
 * assigneeId is required for OPEN→ASSIGNED (T1) and must be absent otherwise;
 * resolutionNote is required for IN_PROGRESS→RESOLVED (T4).
 */
public record TransitionRequest(
        @NotBlank(message = "to is required")
        String to,
        Long assigneeId,
        @Size(max = 2000, message = "resolutionNote must be at most 2000 characters")
        String resolutionNote,
        Long expectedVersion) {
}
