package com.opssphere.incident.dto;

/**
 * Assignment body. assigneeId = eligible engineer/admin to assign or
 * reassign; null = unassign (ASSIGNED → OPEN, T2).
 */
public record AssigneeRequest(Long assigneeId, Long expectedVersion) {
}
