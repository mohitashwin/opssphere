package com.opssphere.sla;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface SlaBreachRepository extends JpaRepository<SlaBreach, Long> {

    /**
     * Idempotent insert: the UNIQUE (incident_id, cycle) constraint makes
     * repeated scheduler runs and concurrent writers no-ops (returns 0).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            INSERT INTO sla_breaches (incident_id, cycle, breach_kind, detected_at, deadline_at)
            VALUES (:incidentId, :cycle, :kind, :detectedAt, :deadlineAt)
            ON CONFLICT (incident_id, cycle) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("incidentId") long incidentId,
            @Param("cycle") int cycle,
            @Param("kind") String kind,
            @Param("detectedAt") Instant detectedAt,
            @Param("deadlineAt") Instant deadlineAt);

    @Query("select count(b) from SlaBreach b where b.createdAt >= :from and b.createdAt < :to")
    long countCreatedBetween(@Param("from") Instant from, @Param("to") Instant to);

    List<SlaBreach> findByIncidentIdOrderByCycle(long incidentId);

    long countByIncidentId(long incidentId);
}
