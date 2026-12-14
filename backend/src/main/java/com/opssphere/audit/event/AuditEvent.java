package com.opssphere.audit.event;

/**
 * Domain event published inside the business transaction (ADR-006).
 * The synchronous AuditListener writes the audit row in the same
 * transaction, so the action and its audit record commit atomically.
 *
 * details must be pre-sanitized by the publisher: credentials, access
 * tokens and refresh tokens are never included.
 */
public record AuditEvent(
        Long actorId,
        String action,
        String entityType,
        Long entityId,
        String details,
        String ipAddress) {

    /** SYSTEM actor marker for non-human actions (scheduler, demo data). */
    public static AuditEvent system(String action, String entityType, Long entityId, String details) {
        return new AuditEvent(null, action, entityType, entityId, details, null);
    }
}
