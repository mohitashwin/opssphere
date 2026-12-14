package com.opssphere.analytics;

import com.opssphere.analytics.dto.*;
import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/**
 * Role-scoped analytics API. Scope is derived from the JWT server-side —
 * the frontend never chooses what it may see. Workload is ADMIN-only.
 */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsService analyticsService;
    private final JwtService jwtService;

    public AnalyticsController(AnalyticsService analyticsService, JwtService jwtService) {
        this.analyticsService = analyticsService;
        this.jwtService = jwtService;
    }

    @GetMapping("/summary")
    public SummaryResponse summary(
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @AuthenticationPrincipal Jwt jwt) {
        return analyticsService.summary(from, to, principal(jwt));
    }

    @GetMapping("/trends")
    public TrendsResponse trends(
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @AuthenticationPrincipal Jwt jwt) {
        return analyticsService.trends(from, to, principal(jwt));
    }

    @GetMapping("/workload")
    @PreAuthorize("hasRole('ADMIN')")
    public List<WorkloadResponse> workload(
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return analyticsService.workload(from, to);
    }

    @GetMapping("/deadlines")
    public DeadlinesResponse deadlines(
            @RequestParam(name = "horizonHours", defaultValue = "24") int horizonHours,
            @AuthenticationPrincipal Jwt jwt) {
        int safeHorizon = Math.min(Math.max(horizonHours, 1), 24 * 30);
        return analyticsService.deadlines(safeHorizon, principal(jwt));
    }

    @GetMapping("/breached")
    public List<BreachedIncidentResponse> breached(
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(name = "limit", defaultValue = "50") int limit,
            @AuthenticationPrincipal Jwt jwt) {
        return analyticsService.breached(from, to, limit, principal(jwt));
    }

    private UserPrincipal principal(Jwt jwt) {
        return jwtService.toPrincipal(jwt);
    }
}
