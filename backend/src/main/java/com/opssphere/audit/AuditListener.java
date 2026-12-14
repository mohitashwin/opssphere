package com.opssphere.audit;

import com.opssphere.audit.event.AuditEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Synchronous, same-transaction audit writer (ADR-006): an exception during
 * the audit insert fails the business action too, so "action without audit"
 * rows cannot exist for committed transactions.
 */
@Component
public class AuditListener {

    private final AuditLogRepository repository;

    public AuditListener(AuditLogRepository repository) {
        this.repository = repository;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onAuditEvent(AuditEvent event) {
        repository.save(new AuditLog(
                event.actorId(),
                AuditSanitizer.sanitizeAction(event.action()),
                event.entityType(),
                event.entityId(),
                AuditSanitizer.sanitizeDetails(event.details()),
                event.ipAddress()));
    }
}
