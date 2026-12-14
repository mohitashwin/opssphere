package com.opssphere.audit;

import com.opssphere.audit.dto.AuditEntryResponse;
import com.opssphere.common.dto.PageResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;

/**
 * Read-only audit viewer (FR-L3): ADMIN-only, append-only — there are
 * intentionally no POST/PATCH/DELETE mappings on this controller.
 */
@RestController
@RequestMapping("/api/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
public class AuditController {

    /** Far-future bound inside Postgres' timestamp range (max year 294276). */
    private static final Instant NO_UPPER_BOUND =
            java.time.LocalDateTime.of(294275, 12, 31, 23, 59).toInstant(ZoneOffset.UTC);

    private final AuditLogRepository repository;

    public AuditController(AuditLogRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public PageResponse<AuditEntryResponse> list(
            @RequestParam(name = "action", required = false) String action,
            @RequestParam(name = "actorId", required = false) Long actorId,
            @RequestParam(name = "entityType", required = false) String entityType,
            @RequestParam(name = "entityId", required = false) Long entityId,
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "sort", defaultValue = "desc") String sort,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        boolean asc = "asc".equalsIgnoreCase(sort.trim());
        // Null Instant parameters cannot be typed by Postgres in "? is null"
        // checks (JDBC sends them untyped), so absent bounds become sentinels
        // that keep every row: EPOCH (no lower bound) and a far-future
        // timestamp still inside Postgres' range (no upper bound).
        Instant fromInstant = from == null
                ? Instant.EPOCH
                : from.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant toInstant = to == null
                ? NO_UPPER_BOUND
                : to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC);

        Page<AuditEntryResponse> result = repository.search(
                actionOrNull(action), actorId, blankToNull(entityType), entityId,
                fromInstant, toInstant, searchPattern(search),
                PageRequest.of(safePage, safeSize,
                        Sort.by(asc ? Sort.Direction.ASC : Sort.Direction.DESC, "createdAt")));
        return PageResponse.from(result);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Pre-lowercased LIKE pattern; columns are lower()'d on the query side. */
    private String searchPattern(String value) {
        String term = blankToNull(value);
        return term == null ? null : "%" + term.toLowerCase(Locale.ROOT) + "%";
    }

    /** Actions are stored uppercase; accept any case from the UI. */
    private String actionOrNull(String value) {
        String normalized = blankToNull(value);
        return normalized == null ? null : normalized.toUpperCase(Locale.ROOT);
    }
}
