package com.opssphere.analytics.dto;

import java.time.LocalDate;
import java.util.List;

public record TrendsResponse(List<TrendPoint> created, List<TrendPoint> resolved) {

    public record TrendPoint(LocalDate day, long count) {
    }
}
