package com.opssphere.analytics.dto;

import java.time.Instant;
import java.util.List;

public record DeadlinesResponse(List<DeadlineIncident> overdue, List<DeadlineIncident> upcoming) {

    public record DeadlineIncident(
            long id,
            String ticketNumber,
            String title,
            String priority,
            String status,
            String assigneeName,
            Instant slaDeadline,
            long minutesRemaining) {
    }
}
