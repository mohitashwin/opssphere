package com.opssphere.incident;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface IncidentHistoryRepository extends JpaRepository<IncidentHistory, Long> {

    @Query("""
            select h from IncidentHistory h left join fetch h.actor
            where h.incident.id = :incidentId
            order by h.createdAt asc, h.id asc
            """)
    List<IncidentHistory> findByIncidentId(@Param("incidentId") Long incidentId);
}
