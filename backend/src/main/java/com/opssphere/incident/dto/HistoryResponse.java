package com.opssphere.incident.dto;

import java.time.Instant;

public record HistoryResponse(
        Long id,
        String action,
        Long actorId,
        String actorName,
        String fromStatus,
        String toStatus,
        String details,
        Instant createdAt) {
}
