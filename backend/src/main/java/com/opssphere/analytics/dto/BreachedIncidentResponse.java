package com.opssphere.analytics.dto;

import java.time.Instant;

public record BreachedIncidentResponse(
        long breachId,
        int cycle,
        String breachKind,
        Instant detectedAt,
        Instant deadlineAt,
        long incidentId,
        String ticketNumber,
        String title,
        String priority,
        String status) {
}
