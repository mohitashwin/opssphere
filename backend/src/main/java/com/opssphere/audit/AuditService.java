package com.opssphere.audit;

import com.opssphere.audit.event.AuditEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Audit write entry points.
 *
 * {@link #record} publishes inside the caller's transaction (atomic with the
 * business action — ADR-006). {@link #recordIndependent} runs in a genuinely
 * new transaction (REQUIRES_NEW) and is used when the surrounding transaction
 * is doomed — notably failed logins, where the AuthenticationException rolls
 * back the login transaction and would otherwise erase the failure audit row.
 */
@Service
public class AuditService {

    private final ApplicationEventPublisher publisher;
    private final TransactionTemplate independentTemplate;

    public AuditService(ApplicationEventPublisher publisher, PlatformTransactionManager transactionManager) {
        this.publisher = publisher;
        this.independentTemplate = new TransactionTemplate(transactionManager);
        this.independentTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Joins the current transaction (ADR-006 same-TX audit). */
    public void record(AuditEvent event) {
        publisher.publishEvent(event);
    }

    /** Persists in a new transaction that survives the caller's rollback. */
    public void recordIndependent(AuditEvent event) {
        independentTemplate.executeWithoutResult(status -> publisher.publishEvent(event));
    }
}
