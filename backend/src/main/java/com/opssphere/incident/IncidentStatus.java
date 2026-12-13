package com.opssphere.incident;

/** Incident workflow statuses (REQUIREMENTS FR-W1). DB values match V1 CHECK. */
public enum IncidentStatus {
    OPEN,
    ASSIGNED,
    IN_PROGRESS,
    RESOLVED,
    CLOSED
}
