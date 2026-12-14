package com.opssphere.sla;

import com.opssphere.incident.Incident;
import jakarta.persistence.*;

import java.time.Instant;

/**
 * Immutable record that an SLA cycle was violated. Rows survive reopenings
 * (historical breach preservation): the cycle number separates successive
 * SLA windows of the same incident, and no API mutates or deletes rows.
 *
 * The UNIQUE (incident_id, cycle) constraint is the duplicate-prevention
 * mechanism for the scheduler and the T4 late-resolution write.
 */
@Entity
@Table(name = "sla_breaches")
public class SlaBreach {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "incident_id", nullable = false)
    private Incident incident;

    @Column(nullable = false)
    private int cycle;

    @Enumerated(EnumType.STRING)
    @Column(name = "breach_kind", nullable = false, length = 20)
    private SlaBreachKind breachKind;

    /** First moment the breach was observed (scheduler) or caused (T4). */
    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt;

    /** Snapshot of the effective deadline that was violated. */
    @Column(name = "deadline_at", nullable = false)
    private Instant deadlineAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SlaBreach() {
    }

    public SlaBreach(Incident incident, int cycle, SlaBreachKind breachKind, Instant detectedAt, Instant deadlineAt) {
        this.incident = incident;
        this.cycle = cycle;
        this.breachKind = breachKind;
        this.detectedAt = detectedAt;
        this.deadlineAt = deadlineAt;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public Incident getIncident() {
        return incident;
    }

    public int getCycle() {
        return cycle;
    }

    public SlaBreachKind getBreachKind() {
        return breachKind;
    }

    public Instant getDetectedAt() {
        return detectedAt;
    }

    public Instant getDeadlineAt() {
        return deadlineAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
