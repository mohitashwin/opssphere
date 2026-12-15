package com.opssphere.sla;

import com.opssphere.audit.AuditActions;
import com.opssphere.audit.AuditService;
import com.opssphere.audit.event.AuditEvent;
import com.opssphere.incident.Incident;
import com.opssphere.incident.IncidentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Lightweight SLA breach monitor (no Kafka/Redis/microservices).
 *
 * Every sweep:
 *  - finds active incidents whose effective deadline has passed;
 *  - inserts one breach row per (incident, cycle) with ON CONFLICT DO NOTHING,
 *    so repeated runs are idempotent and concurrent schedulers are safe —
 *    the database, not the application, decides who wins;
 *  - audits each newly recorded breach in the same transaction as the insert;
 *  - isolates failures per incident: one bad row is logged and skipped, the
 *    next sweep retries it (idempotent), so the monitor self-recovers.
 *
 * Resolutions that happen after the deadline are recorded synchronously by
 * IncidentService (T4) and never depend on this scheduler having run.
 */
@Component
@ConditionalOnProperty(name = "opssphere.sla.monitor-enabled", havingValue = "true", matchIfMissing = true)
public class SlaMonitorScheduler {

    private static final Logger log = LoggerFactory.getLogger(SlaMonitorScheduler.class);

    private final IncidentRepository incidentRepository;
    private final SlaBreachRepository slaBreachRepository;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final io.micrometer.core.instrument.MeterRegistry meterRegistry;

    public SlaMonitorScheduler(
            IncidentRepository incidentRepository,
            SlaBreachRepository slaBreachRepository,
            AuditService auditService,
            TransactionTemplate transactionTemplate,
            Clock clock,
            io.micrometer.core.instrument.MeterRegistry meterRegistry) {
        this.incidentRepository = incidentRepository;
        this.slaBreachRepository = slaBreachRepository;
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
    }

    @Scheduled(
            fixedDelayString = "${opssphere.sla.monitor-interval-ms:60000}",
            initialDelayString = "${opssphere.sla.monitor-initial-delay-ms:5000}")
    public void monitor() {
        long start = System.nanoTime();
        try {
            int recorded = monitorOnce();
            if (recorded > 0) {
                log.info("SLA monitor recorded {} new breach(es)", recorded);
            }
            meterRegistry.counter("opssphere.sla.monitor.runs").increment();
        } catch (RuntimeException ex) {
            meterRegistry.counter("opssphere.sla.monitor.failures").increment();
            throw ex;
        } finally {
            meterRegistry.timer("opssphere.sla.monitor").record(System.nanoTime() - start,
                    java.util.concurrent.TimeUnit.NANOSECONDS);
        }
    }

    /**
     * One sweep; public so tests can drive it with a controlled clock instead
     * of sleeping. Returns the number of newly recorded breaches.
     */
    public int monitorOnce() {
        Instant now = clock.instant();
        List<Incident> overdue = incidentRepository.findActiveOverdue(now);
        int recorded = 0;
        for (Incident incident : overdue) {
            try {
                Integer inserted = transactionTemplate.execute(status -> {
                    int rows = slaBreachRepository.insertIfAbsent(
                            incident.getId(),
                            incident.getSlaCycle(),
                            SlaBreachKind.OVERDUE_ACTIVE.name(),
                            now,
                            incident.getSlaDeadline());
                    if (rows > 0) {
                        auditService.record(AuditEvent.system(
                                AuditActions.SLA_BREACHED, "INCIDENT", incident.getId(),
                                "SLA breached (overdue) on " + incident.getTicketNumber()
                                        + " cycle " + incident.getSlaCycle()
                                        + "; deadline was " + incident.getSlaDeadline()));
                    }
                    return rows;
                });
                if (inserted != null) {
                    recorded += inserted;
                    if (inserted > 0) {
                        meterRegistry.counter("opssphere.sla.breaches",
                                "kind", SlaBreachKind.OVERDUE_ACTIVE.name()).increment(inserted);
                    }
                }
            } catch (RuntimeException e) {
                // Per-incident isolation: log, continue, retry next sweep.
                log.error("SLA breach recording failed for {}", incident.getTicketNumber(), e);
                meterRegistry.counter("opssphere.sla.monitor.incident_errors").increment();
            }
        }
        return recorded;
    }
}
