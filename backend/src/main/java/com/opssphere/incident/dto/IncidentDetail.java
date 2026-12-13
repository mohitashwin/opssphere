package com.opssphere.incident.dto;

import java.time.Instant;

public record IncidentDetail(
        Long id,
        String ticketNumber,
        String title,
        String description,
        String status,
        String priority,
        Long categoryId,
        String categoryName,
        Long reporterId,
        String reporterName,
        Long assigneeId,
        String assigneeName,
        Long slaPolicyId,
        int slaResolutionMinutes,
        Instant originalSlaDeadline,
        Instant slaDeadline,
        Instant resolvedAt,
        Instant closedAt,
        Instant createdAt,
        Instant updatedAt,
        Long version) {
}
