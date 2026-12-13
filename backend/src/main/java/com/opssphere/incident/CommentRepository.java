package com.opssphere.incident;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface CommentRepository extends JpaRepository<Comment, Long> {

    @Query("""
            select c from Comment c join fetch c.author
            where c.incident.id = :incidentId
            order by c.createdAt asc
            """)
    List<Comment> findByIncidentIdOrderByCreatedAt(@Param("incidentId") Long incidentId);

    @Query("""
            select c from Comment c join fetch c.author
            where c.incident.id = :incidentId and c.kind = :kind
            order by c.createdAt asc
            """)
    List<Comment> findByIncidentIdAndKind(
            @Param("incidentId") Long incidentId, @Param("kind") CommentKind kind);
}
