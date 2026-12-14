package com.opssphere.audit.dto;

import java.time.Instant;

public record AuditEntryResponse(
        long id,
        Long actorId,
        String actorEmail,
        String action,
        String entityType,
        Long entityId,
        String details,
        String ipAddress,
        Instant createdAt) {
}
