package com.opssphere.incident;

import java.time.Instant;

/**
 * List-row projection for incident search: one query, no lazy loads (no N+1).
 * Reporter/assignee names are pre-concatenated in SQL.
 */
public record IncidentSummary(
        Long id,
        String ticketNumber,
        String title,
        IncidentStatus status,
        IncidentPriority priority,
        Long categoryId,
        String categoryName,
        Long reporterId,
        String reporterName,
        Long assigneeId,
        String assigneeName,
        Instant slaDeadline,
        Instant originalSlaDeadline,
        Instant createdAt,
        Instant updatedAt,
        Long version) {
}
