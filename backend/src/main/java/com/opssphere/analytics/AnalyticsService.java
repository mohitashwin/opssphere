package com.opssphere.analytics;

import com.opssphere.analytics.dto.*;
import com.opssphere.security.UserPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Role-scoped analytics (FR-D1/FR-D2). Every number comes from an aggregate
 * query in AnalyticsRepository — nothing is computed by loading incidents.
 *
 * Metric definitions (UTC):
 *  - totals/distributions: incidents with created_at in [from, to)
 *  - avgResolutionMinutes: AVG(resolved_at - created_at) over incidents
 *    resolved in [from, to) (wall-clock, includes reopened pauses)
 *  - slaCompliancePercent: resolved in range where resolved_at <= sla_deadline
 *    divided by resolved in range (0 when the denominator is 0)
 *  - breachedCount: sla_breaches rows created in [from, to)
 */
@Service
public class AnalyticsService {

    static final int SCOPE_ADMIN = 0;
    static final int SCOPE_ENGINEER = 1;
    static final int SCOPE_EMPLOYEE = 2;

    private final AnalyticsRepository repository;
    private final Clock clock;

    public AnalyticsService(AnalyticsRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public SummaryResponse summary(LocalDate from, LocalDate to, UserPrincipal principal) {
        Instant[] range = range(from, to);
        int mode = scopeMode(principal);
        long user = principal.id();

        AnalyticsRepository.TotalRow totals = repository.totals(range[0], range[1], mode, user);
        AnalyticsRepository.ResolutionRow resolution =
                repository.resolutionStats(range[0], range[1], mode, user);
        long breached = repository.countBreaches(range[0], range[1], mode, user);

        double compliance = resolution.resolved() == 0
                ? 0.0
                : Math.round((resolution.onTime() * 1000.0) / resolution.resolved()) / 10.0;
        double avgMinutes = resolution.avgSeconds() == null
                ? 0.0
                : Math.round(resolution.avgSeconds().doubleValue() / 6.0) / 10.0;

        List<SummaryResponse.KeyCount> byStatus = new ArrayList<>();
        for (AnalyticsRepository.StatusCount row : repository.countByStatus(range[0], range[1], mode, user)) {
            byStatus.add(new SummaryResponse.KeyCount(row.status(), row.cnt()));
        }
        List<SummaryResponse.KeyCount> byPriority = new ArrayList<>();
        for (AnalyticsRepository.PriorityCount row : repository.countByPriority(range[0], range[1], mode, user)) {
            byPriority.add(new SummaryResponse.KeyCount(row.priority(), row.cnt()));
        }
        List<SummaryResponse.CategoryCount> byCategory = new ArrayList<>();
        for (AnalyticsRepository.CategoryCountRow row : repository.countByCategory(range[0], range[1], mode, user)) {
            byCategory.add(new SummaryResponse.CategoryCount(row.categoryId(), row.categoryName(), row.cnt()));
        }

        return new SummaryResponse(
                totals.total(),
                totals.openCount(),
                totals.resolvedStatusCount(),
                totals.openCritical(),
                resolution.resolved(),
                resolution.onTime(),
                compliance,
                breached,
                avgMinutes,
                byStatus,
                byPriority,
                byCategory);
    }

    @Transactional(readOnly = true)
    public TrendsResponse trends(LocalDate from, LocalDate to, UserPrincipal principal) {
        Instant[] range = range(from, to);
        int mode = scopeMode(principal);
        long user = principal.id();
        return new TrendsResponse(
                toPoints(repository.createdTrends(range[0], range[1], mode, user)),
                toPoints(repository.resolvedTrends(range[0], range[1], mode, user)));
    }

    /** Engineer workload is an oversight metric: ADMIN only. */
    @Transactional(readOnly = true)
    public List<WorkloadResponse> workload(LocalDate from, LocalDate to) {
        Instant[] range = range(from, to);
        return repository.workload(range[0], range[1]).stream()
                .map(r -> new WorkloadResponse(
                        r.userId(), r.name(), r.email(),
                        r.openCount(), r.resolvedCount(), r.breachedCount()))
                .toList();
    }

    @Transactional(readOnly = true)
    public DeadlinesResponse deadlines(int horizonHours, UserPrincipal principal) {
        Instant now = clock.instant();
        Instant horizon = now.plus(Duration.ofHours(horizonHours));
        List<AnalyticsRepository.DeadlineRow> rows =
                repository.deadlines(horizon, scopeMode(principal), principal.id());
        List<DeadlinesResponse.DeadlineIncident> overdue = new ArrayList<>();
        List<DeadlinesResponse.DeadlineIncident> upcoming = new ArrayList<>();
        for (AnalyticsRepository.DeadlineRow row : rows) {
            long minutes = Duration.between(now, row.slaDeadline()).toMinutes();
            DeadlinesResponse.DeadlineIncident entry = new DeadlinesResponse.DeadlineIncident(
                    row.id(), row.ticketNumber(), row.title(), row.priority(), row.status(),
                    row.assigneeName(), row.slaDeadline(), minutes);
            (minutes < 0 ? overdue : upcoming).add(entry);
        }
        return new DeadlinesResponse(overdue, upcoming);
    }

    @Transactional(readOnly = true)
    public List<BreachedIncidentResponse> breached(LocalDate from, LocalDate to, int limit, UserPrincipal principal) {
        Instant[] range = range(from, to);
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        return repository.recentBreaches(range[0], range[1], scopeMode(principal), principal.id(), safeLimit)
                .stream()
                .map(r -> new BreachedIncidentResponse(
                        r.breachId(), r.cycle(), r.breachKind(), r.detectedAt(), r.deadlineAt(),
                        r.incidentId(), r.ticketNumber(), r.title(), r.priority(), r.status()))
                .toList();
    }

    // ------------------------------------------------------------- helpers

    private Instant[] range(LocalDate from, LocalDate to) {
        Instant now = clock.instant();
        LocalDate defaultTo = now.atZone(ZoneOffset.UTC).toLocalDate().plusDays(1);
        LocalDate defaultFrom = defaultTo.minusDays(30);
        LocalDate effectiveFrom = from != null ? from : defaultFrom;
        LocalDate effectiveTo = to != null ? to.plusDays(1) : defaultTo; // inclusive date -> exclusive bound
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw com.opssphere.common.exception.ApiException.badRequest(
                    "INVALID_RANGE", "from must be on or before to");
        }
        return new Instant[]{
                effectiveFrom.atStartOfDay().toInstant(ZoneOffset.UTC),
                effectiveTo.atStartOfDay().toInstant(ZoneOffset.UTC)};
    }

    private int scopeMode(UserPrincipal principal) {
        if (principal.roles().contains("ADMIN")) {
            return SCOPE_ADMIN;
        }
        return principal.roles().contains("ENGINEER") ? SCOPE_ENGINEER : SCOPE_EMPLOYEE;
    }

    private List<TrendsResponse.TrendPoint> toPoints(List<AnalyticsRepository.TrendRow> rows) {
        return rows.stream()
                .map(r -> new TrendsResponse.TrendPoint(r.day(), r.cnt()))
                .toList();
    }
}
