package com.opssphere.incident;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.util.ArrayList;
import java.util.List;

/**
 * Criteria-based search: dynamic predicates, server-side visibility scope and
 * whitelisted ordering (priority uses a CASE rank — alphabetical order would
 * be wrong: CRITICAL < HIGH < LOW < MEDIUM). One content query + one count
 * query; projection joins are all ManyToOne/LEFT so there is no row fan-out.
 */
public class IncidentSearchRepositoryImpl implements IncidentSearchRepository {

    @PersistenceContext
    private EntityManager em;

    @Override
    public Page<IncidentSummary> search(
            String search,
            IncidentStatus status,
            IncidentPriority priority,
            Long categoryId,
            Long assigneeId,
            Long reporterId,
            Long scopeAssigneeId,
            Long scopeReporterId,
            String sortField,
            boolean sortAscending,
            Pageable pageable) {

        CriteriaBuilder cb = em.getCriteriaBuilder();

        CriteriaQuery<IncidentSummary> cq = cb.createQuery(IncidentSummary.class);
        Root<Incident> root = cq.from(Incident.class);
        Join<Incident, Category> category = root.join("category", JoinType.INNER);
        Join<Incident, com.opssphere.user.User> reporter = root.join("reporter", JoinType.INNER);
        Join<Incident, com.opssphere.user.User> assignee = root.join("assignee", JoinType.LEFT);

        cq.where(predicates(cb, root, category, reporter, assignee,
                search, status, priority, categoryId, assigneeId, reporterId,
                scopeAssigneeId, scopeReporterId));
        cq.orderBy(orders(cb, root, sortField, sortAscending));
        cq.multiselect(
                root.get("id"),
                root.get("ticketNumber"),
                root.get("title"),
                root.get("status"),
                root.get("priority"),
                category.get("id"),
                category.get("name"),
                reporter.get("id"),
                name(cb, reporter),
                assignee.get("id"),
                name(cb, assignee),
                root.get("slaDeadline"),
                root.get("originalSlaDeadline"),
                root.get("createdAt"),
                root.get("updatedAt"),
                root.get("version"));

        TypedQuery<IncidentSummary> query = em.createQuery(cq);
        query.setFirstResult(pageable.getPageNumber() * pageable.getPageSize());
        query.setMaxResults(pageable.getPageSize());
        List<IncidentSummary> content = query.getResultList();

        CriteriaQuery<Long> countCq = cb.createQuery(Long.class);
        Root<Incident> countRoot = countCq.from(Incident.class);
        Join<Incident, Category> countCategory = countRoot.join("category", JoinType.INNER);
        Join<Incident, com.opssphere.user.User> countReporter = countRoot.join("reporter", JoinType.INNER);
        Join<Incident, com.opssphere.user.User> countAssignee = countRoot.join("assignee", JoinType.LEFT);
        countCq.select(cb.count(countRoot));
        countCq.where(predicates(cb, countRoot, countCategory, countReporter, countAssignee,
                search, status, priority, categoryId, assigneeId, reporterId,
                scopeAssigneeId, scopeReporterId));
        long total = em.createQuery(countCq).getSingleResult();

        return new PageImpl<>(content, pageable, total);
    }

    private List<Predicate> predicates(
            CriteriaBuilder cb,
            Root<Incident> root,
            Join<Incident, Category> category,
            Join<Incident, com.opssphere.user.User> reporter,
            Join<Incident, com.opssphere.user.User> assignee,
            String search,
            IncidentStatus status,
            IncidentPriority priority,
            Long categoryId,
            Long assigneeId,
            Long reporterId,
            Long scopeAssigneeId,
            Long scopeReporterId) {

        List<Predicate> predicates = new ArrayList<>();
        if (search != null && !search.isBlank()) {
            String pattern = "%" + search.trim().toLowerCase() + "%";
            predicates.add(cb.or(
                    cb.like(cb.lower(root.get("ticketNumber")), pattern),
                    cb.like(cb.lower(root.get("title")), pattern)));
        }
        if (status != null) {
            predicates.add(cb.equal(root.get("status"), status));
        }
        if (priority != null) {
            predicates.add(cb.equal(root.get("priority"), priority));
        }
        if (categoryId != null) {
            predicates.add(cb.equal(category.get("id"), categoryId));
        }
        if (assigneeId != null) {
            predicates.add(cb.equal(assignee.get("id"), assigneeId));
        }
        if (reporterId != null) {
            predicates.add(cb.equal(reporter.get("id"), reporterId));
        }
        // Server-side visibility scope (R2/R3): both set = engineer (assigned OR own),
        // reporter only = employee (own only), neither = admin (all).
        if (scopeAssigneeId != null && scopeReporterId != null) {
            predicates.add(cb.or(
                    cb.equal(assignee.get("id"), scopeAssigneeId),
                    cb.equal(reporter.get("id"), scopeReporterId)));
        } else if (scopeReporterId != null) {
            predicates.add(cb.equal(reporter.get("id"), scopeReporterId));
        } else if (scopeAssigneeId != null) {
            predicates.add(cb.equal(assignee.get("id"), scopeAssigneeId));
        }
        return predicates;
    }

    private List<Order> orders(CriteriaBuilder cb, Root<Incident> root, String sortField, boolean ascending) {
        Expression<?> field = switch (sortField == null ? "CREATED" : sortField) {
            case "UPDATED" -> root.get("updatedAt");
            case "SLA_DEADLINE" -> root.get("slaDeadline");
            case "TICKET" -> root.get("ticketNumber");
            case "PRIORITY" -> cb.selectCase()
                    .when(cb.equal(root.get("priority"), IncidentPriority.CRITICAL), 1)
                    .when(cb.equal(root.get("priority"), IncidentPriority.HIGH), 2)
                    .when(cb.equal(root.get("priority"), IncidentPriority.MEDIUM), 3)
                    .otherwise(4);
            default -> root.get("createdAt");
        };
        List<Order> orders = new ArrayList<>();
        orders.add(ascending ? cb.asc(field) : cb.desc(field));
        orders.add(cb.desc(root.get("id")));
        return orders;
    }

    private Expression<String> name(CriteriaBuilder cb, Join<Incident, com.opssphere.user.User> user) {
        return cb.concat(cb.concat(user.get("firstName"), " "), user.get("lastName"));
    }
}
