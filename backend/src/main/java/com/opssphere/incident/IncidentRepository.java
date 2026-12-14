package com.opssphere.incident;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface IncidentRepository extends JpaRepository<Incident, Long>, IncidentSearchRepository {

    @EntityGraph(attributePaths = {"category", "reporter", "assignee", "slaPolicy"})
    Optional<Incident> findByTicketNumber(String ticketNumber);

    boolean existsByTicketNumber(String ticketNumber);

    @Query("select count(i) from Incident i where i.ticketNumber like concat(:prefix, '%')")
    long countByTicketPrefix(@Param("prefix") String prefix);

    @EntityGraph(attributePaths = {"category", "reporter", "assignee", "slaPolicy"})
    Optional<Incident> findWithDetailsById(Long id);

    /** Active incidents whose effective SLA deadline has passed (FR-S4). */
    @Query("""
            select i from Incident i
            where i.status in (com.opssphere.incident.IncidentStatus.OPEN,
                               com.opssphere.incident.IncidentStatus.ASSIGNED,
                               com.opssphere.incident.IncidentStatus.IN_PROGRESS)
              and i.slaDeadline < :now
            """)
    List<Incident> findActiveOverdue(@Param("now") Instant now);
}
