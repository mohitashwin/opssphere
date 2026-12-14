package com.opssphere.audit;

import com.opssphere.audit.dto.AuditEntryResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    /**
     * Search filter: {@code pattern} is a pre-lowercased {@code %term%}
     * string (or null); {@code from}/{@code to} are always non-null sentinels
     * from the controller (EPOCH / far-future). Two Postgres quirks shaped
     * this query: the parameter must never be the argument of lower() (an
     * untyped null resolves to bytea), and Instant parameters must never sit
     * in a bare "? is null" check (pgJDBC sends them untyped and Postgres
     * cannot infer a type from IS NULL alone).
     */
    @Query("""
            select new com.opssphere.audit.dto.AuditEntryResponse(
                a.id, a.actorId, u.email, a.action, a.entityType, a.entityId,
                a.details, a.ipAddress, a.createdAt)
            from AuditLog a
            left join com.opssphere.user.User u on u.id = a.actorId
            where (:action is null or a.action = :action)
              and (:actorId is null or a.actorId = :actorId)
              and (:entityType is null or a.entityType = :entityType)
              and (:entityId is null or a.entityId = :entityId)
              and a.createdAt >= :from
              and a.createdAt < :to
              and (:pattern is null
                   or lower(a.details) like :pattern
                   or lower(a.action) like :pattern
                   or lower(u.email) like :pattern)
            """)
    Page<AuditEntryResponse> search(
            @Param("action") String action,
            @Param("actorId") Long actorId,
            @Param("entityType") String entityType,
            @Param("entityId") Long entityId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("pattern") String pattern,
            Pageable pageable);
}
