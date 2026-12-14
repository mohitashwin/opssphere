package com.opssphere.sla;

/** Why an SLA cycle was breached. */
public enum SlaBreachKind {
    /** Deadline passed while the incident was still active (scheduler-detected). */
    OVERDUE_ACTIVE,
    /** Incident was resolved after its effective deadline (transition-recorded). */
    RESOLVED_LATE
}
