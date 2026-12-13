package com.opssphere.incident;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;

/**
 * Dynamic incident search fragment: filters, server-side visibility scope and
 * whitelisted sorting (incl. priority rank) executed entirely in the database.
 */
public interface IncidentSearchRepository {

    Page<IncidentSummary> search(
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
            Pageable pageable);
}
