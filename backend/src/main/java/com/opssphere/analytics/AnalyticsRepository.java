package com.opssphere.analytics;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Aggregation queries run by the database, never in memory.
 *
 * Scope params (identical on every query):
 *   scopeMode 0 = ADMIN (all), 1 = ENGINEER (assigned OR reported),
 *             2 = EMPLOYEE (reported only); scopeUser = the actor's id
 *             (ignored when scopeMode = 0).
 * All date grouping is done in UTC (date_trunc ... AT TIME ZONE 'UTC').
 * Camel-case aliases are quoted because Postgres folds unquoted identifiers
 * to lowercase, which would break DTO constructor matching.
 * Postgres-only by project decision (single store, no portability layer).
 */
public interface AnalyticsRepository extends JpaRepository<com.opssphere.incident.Incident, Long> {

    String SCOPE = """
            (:scopeMode = 0
              OR (:scopeMode = 1 AND (i.assignee_id = :scopeUser OR i.reporter_id = :scopeUser))
              OR (:scopeMode = 2 AND i.reporter_id = :scopeUser))\
            """;

    record StatusCount(String status, long cnt) {
    }

    record PriorityCount(String priority, long cnt) {
    }

    record CategoryCountRow(Long categoryId, String categoryName, long cnt) {
    }

    record TotalRow(long total, long openCount, long resolvedStatusCount, long openCritical) {
    }

    record ResolutionRow(long resolved, long onTime, java.math.BigDecimal avgSeconds) {
    }

    record TrendRow(LocalDate day, long cnt) {
    }

    @Query(value = """
            SELECT status, count(*) AS cnt
            FROM incidents i
            WHERE i.created_at >= :from AND i.created_at < :to AND """ + SCOPE + """
            GROUP BY status
            """, nativeQuery = true)
    List<StatusCount> countByStatus(@Param("from") Instant from, @Param("to") Instant to,
                                    @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    @Query(value = """
            SELECT priority, count(*) AS cnt
            FROM incidents i
            WHERE i.created_at >= :from AND i.created_at < :to AND """ + SCOPE + """
            GROUP BY priority
            """, nativeQuery = true)
    List<PriorityCount> countByPriority(@Param("from") Instant from, @Param("to") Instant to,
                                        @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    @Query(value = """
            SELECT i.category_id AS "categoryId", c.name AS "categoryName", count(*) AS cnt
            FROM incidents i
            JOIN categories c ON c.id = i.category_id
            WHERE i.created_at >= :from AND i.created_at < :to AND """ + SCOPE + """
            GROUP BY i.category_id, c.name
            ORDER BY cnt DESC
            """, nativeQuery = true)
    List<CategoryCountRow> countByCategory(@Param("from") Instant from, @Param("to") Instant to,
                                           @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    @Query(value = """
            SELECT count(*) AS total,
                   count(*) FILTER (WHERE status IN ('OPEN','ASSIGNED','IN_PROGRESS')) AS "openCount",
                   count(*) FILTER (WHERE status IN ('RESOLVED','CLOSED')) AS "resolvedStatusCount",
                   count(*) FILTER (WHERE status IN ('OPEN','ASSIGNED','IN_PROGRESS') AND priority = 'CRITICAL') AS "openCritical"
            FROM incidents i
            WHERE i.created_at >= :from AND i.created_at < :to AND """ + SCOPE, nativeQuery = true)
    TotalRow totals(@Param("from") Instant from, @Param("to") Instant to,
                    @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    @Query(value = """
            SELECT count(*) AS resolved,
                   count(*) FILTER (WHERE resolved_at <= sla_deadline) AS onTime,
                   AVG(EXTRACT(EPOCH FROM (resolved_at - created_at))) AS "avgSeconds"
            FROM incidents i
            WHERE i.resolved_at >= :from AND i.resolved_at < :to AND """ + SCOPE, nativeQuery = true)
    ResolutionRow resolutionStats(@Param("from") Instant from, @Param("to") Instant to,
                                  @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    @Query(value = """
            SELECT count(*) AS cnt
            FROM sla_breaches b
            JOIN incidents i ON i.id = b.incident_id
            WHERE b.created_at >= :from AND b.created_at < :to AND """ + SCOPE, nativeQuery = true)
    long countBreaches(@Param("from") Instant from, @Param("to") Instant to,
                       @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    @Query(value = """
            SELECT date_trunc('day', created_at AT TIME ZONE 'UTC')::date AS day, count(*) AS cnt
            FROM incidents i
            WHERE i.created_at >= :from AND i.created_at < :to AND """ + SCOPE + """
            GROUP BY 1 ORDER BY 1
            """, nativeQuery = true)
    List<TrendRow> createdTrends(@Param("from") Instant from, @Param("to") Instant to,
                                 @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    @Query(value = """
            SELECT date_trunc('day', resolved_at AT TIME ZONE 'UTC')::date AS day, count(*) AS cnt
            FROM incidents i
            WHERE i.resolved_at >= :from AND i.resolved_at < :to AND """ + SCOPE + """
            GROUP BY 1 ORDER BY 1
            """, nativeQuery = true)
    List<TrendRow> resolvedTrends(@Param("from") Instant from, @Param("to") Instant to,
                                  @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    record WorkloadRow(Long userId, String name, String email,
                       long openCount, long resolvedCount, long breachedCount) {
    }

    @Query(value = """
            SELECT u.id AS "userId",
                   u.first_name || ' ' || u.last_name AS name,
                   u.email AS email,
                   count(*) FILTER (WHERE i.status IN ('OPEN','ASSIGNED','IN_PROGRESS')) AS "openCount",
                   count(DISTINCT i.id) FILTER (WHERE i.resolved_at >= :from AND i.resolved_at < :to) AS "resolvedCount",
                   count(DISTINCT b.id) AS "breachedCount"
            FROM users u
            JOIN user_roles ur ON ur.user_id = u.id
            JOIN roles r ON r.id = ur.role_id AND r.name IN ('ENGINEER','ADMIN')
            JOIN incidents i ON i.assignee_id = u.id
            LEFT JOIN sla_breaches b ON b.incident_id = i.id
            WHERE u.enabled = true
            GROUP BY u.id, u.first_name, u.last_name, u.email
            HAVING count(*) FILTER (WHERE i.status IN ('OPEN','ASSIGNED','IN_PROGRESS')) > 0
                OR count(DISTINCT i.id) FILTER (WHERE i.resolved_at >= :from AND i.resolved_at < :to) > 0
            ORDER BY "openCount" DESC, name
            """, nativeQuery = true)
    List<WorkloadRow> workload(@Param("from") Instant from, @Param("to") Instant to);

    record DeadlineRow(Long id, String ticketNumber, String title, String priority, String status,
                       String assigneeName, Instant slaDeadline, Instant createdAt) {
    }

    @Query(value = """
            SELECT i.id, i.ticket_number AS "ticketNumber", i.title, i.priority, i.status,
                   u.first_name || ' ' || u.last_name AS "assigneeName",
                   i.sla_deadline AS "slaDeadline", i.created_at AS "createdAt"
            FROM incidents i
            LEFT JOIN users u ON u.id = i.assignee_id
            WHERE i.status IN ('OPEN','ASSIGNED','IN_PROGRESS')
              AND i.sla_deadline < :horizon
              AND """ + SCOPE + """
            ORDER BY i.sla_deadline
            LIMIT 100
            """, nativeQuery = true)
    List<DeadlineRow> deadlines(@Param("horizon") Instant horizon,
                                @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser);

    record BreachRow(Long breachId, int cycle, String breachKind, Instant detectedAt, Instant deadlineAt,
                     Long incidentId, String ticketNumber, String title, String priority, String status) {
    }

    @Query(value = """
            SELECT b.id AS "breachId", b.cycle, b.breach_kind AS "breachKind",
                   b.detected_at AS "detectedAt", b.deadline_at AS "deadlineAt",
                   i.id AS "incidentId", i.ticket_number AS "ticketNumber", i.title,
                   i.priority, i.status
            FROM sla_breaches b
            JOIN incidents i ON i.id = b.incident_id
            WHERE b.created_at >= :from AND b.created_at < :to AND """ + SCOPE + """
            ORDER BY b.detected_at DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<BreachRow> recentBreaches(@Param("from") Instant from, @Param("to") Instant to,
                                   @Param("scopeMode") int scopeMode, @Param("scopeUser") long scopeUser,
                                   @Param("limit") int limit);
}
