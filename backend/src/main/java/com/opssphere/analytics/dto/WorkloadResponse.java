package com.opssphere.analytics.dto;

public record WorkloadResponse(long userId, String name, String email,
                               long openCount, long resolvedCount, long breachedCount) {
}
