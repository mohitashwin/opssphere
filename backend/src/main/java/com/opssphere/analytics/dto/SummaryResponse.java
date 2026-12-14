package com.opssphere.analytics.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** One aggregate payload for the dashboard (FR-D1). */
public record SummaryResponse(
        long total,
        long open,
        long resolvedStatus,
        long openCritical,
        long resolvedInWindow,
        long slaOnTime,
        double slaCompliancePercent,
        long breachedCount,
        double avgResolutionMinutes,
        List<KeyCount> byStatus,
        List<KeyCount> byPriority,
        List<CategoryCount> byCategory) {

    public record KeyCount(String key, long count) {
    }

    public record CategoryCount(Long id, String name, long count) {
    }
}
