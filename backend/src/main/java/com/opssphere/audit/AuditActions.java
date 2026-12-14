package com.opssphere.audit;

/**
 * Canonical audit action names (FR-L1). Stored as plain strings so the
 * append-only log never depends on enum migrations.
 */
public final class AuditActions {

    public static final String LOGIN_SUCCESS = "AUTH_LOGIN_SUCCESS";
    public static final String LOGIN_FAILURE = "AUTH_LOGIN_FAILURE";
    public static final String LOGOUT = "AUTH_LOGOUT";

    public static final String USER_CREATED = "USER_CREATED";
    public static final String USER_UPDATED = "USER_UPDATED";
    public static final String USER_ROLES_CHANGED = "USER_ROLES_CHANGED";
    public static final String USER_ENABLED = "USER_ENABLED";
    public static final String USER_DISABLED = "USER_DISABLED";

    public static final String INCIDENT_CREATED = "INCIDENT_CREATED";
    public static final String INCIDENT_UPDATED = "INCIDENT_UPDATED";
    public static final String INCIDENT_ASSIGNED = "INCIDENT_ASSIGNED";
    public static final String INCIDENT_STATUS_CHANGED = "INCIDENT_STATUS_CHANGED";
    public static final String COMMENT_ADDED = "COMMENT_ADDED";

    public static final String SLA_POLICY_UPDATED = "SLA_POLICY_UPDATED";
    public static final String SLA_BREACHED = "SLA_BREACHED";

    public static final String DEMO_DATA_CREATED = "DEMO_DATA_CREATED";

    private AuditActions() {
    }
}
