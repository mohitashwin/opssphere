package com.opssphere.incident;

import com.opssphere.common.dto.PageResponse;
import com.opssphere.incident.dto.*;
import com.opssphere.idempotency.IdempotencyService;
import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Incident endpoints. All paths are authenticated; visibility and actor rules
 * are enforced in IncidentService (out-of-scope incidents return 404).
 * Path identifier = ticket number (ARCHITECTURE §7).
 */
@RestController
@RequestMapping("/api/incidents")
public class IncidentController {

    private final IncidentService incidentService;
    private final JwtService jwtService;
    private final IdempotencyService idempotencyService;

    public IncidentController(IncidentService incidentService, JwtService jwtService,
                              IdempotencyService idempotencyService) {
        this.incidentService = incidentService;
        this.jwtService = jwtService;
        this.idempotencyService = idempotencyService;
    }

    @PostMapping
    public ResponseEntity<IncidentDetail> create(
            @Valid @RequestBody CreateIncidentRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt) {
        UserPrincipal principal = principal(jwt);
        IdempotencyService.Result<IncidentDetail> result = idempotencyService.execute(
                principal.id(), "INCIDENT_CREATE", idempotencyKey,
                idempotencyService.fingerprint(request),
                () -> incidentService.create(request, principal),
                HttpStatus.CREATED.value(), IncidentDetail.class);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @GetMapping
    public PageResponse<IncidentSummary> list(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "status", required = false) IncidentStatus status,
            @RequestParam(name = "priority", required = false) IncidentPriority priority,
            @RequestParam(name = "categoryId", required = false) Long categoryId,
            @RequestParam(name = "assigneeId", required = false) Long assigneeId,
            @RequestParam(name = "reporterId", required = false) Long reporterId,
            @RequestParam(name = "sort", required = false, defaultValue = "CREATED") String sort,
            @RequestParam(name = "asc", required = false, defaultValue = "false") boolean asc,
            @RequestParam(name = "page", required = false, defaultValue = "0") int page,
            @RequestParam(name = "size", required = false, defaultValue = "20") int size,
            @AuthenticationPrincipal Jwt jwt) {
        return incidentService.list(search, status, priority, categoryId, assigneeId,
                reporterId, sort, asc, page, size, principal(jwt));
    }

    @GetMapping("/{ticketNumber}")
    public IncidentDetail get(@PathVariable String ticketNumber, @AuthenticationPrincipal Jwt jwt) {
        return incidentService.get(ticketNumber, principal(jwt));
    }

    @PutMapping("/{ticketNumber}")
    public IncidentDetail update(
            @PathVariable String ticketNumber,
            @Valid @RequestBody UpdateIncidentRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return incidentService.update(ticketNumber, request, principal(jwt));
    }

    @PutMapping("/{ticketNumber}/assignee")
    public IncidentDetail assign(
            @PathVariable String ticketNumber,
            @Valid @RequestBody AssigneeRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return incidentService.assign(ticketNumber, request, principal(jwt));
    }

    @PostMapping("/{ticketNumber}/transition")
    public IncidentDetail transition(
            @PathVariable String ticketNumber,
            @Valid @RequestBody TransitionRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return incidentService.transition(ticketNumber, request, principal(jwt));
    }

    @GetMapping("/{ticketNumber}/comments")
    public List<CommentResponse> comments(@PathVariable String ticketNumber,
            @AuthenticationPrincipal Jwt jwt) {
        return incidentService.comments(ticketNumber, principal(jwt));
    }

    @PostMapping("/{ticketNumber}/comments")
    public ResponseEntity<CommentResponse> addComment(
            @PathVariable String ticketNumber,
            @Valid @RequestBody CommentRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        CommentResponse created = incidentService.addComment(ticketNumber, request, principal(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/{ticketNumber}/history")
    public List<HistoryResponse> history(@PathVariable String ticketNumber,
            @AuthenticationPrincipal Jwt jwt) {
        return incidentService.history(ticketNumber, principal(jwt));
    }

    private UserPrincipal principal(Jwt jwt) {
        return jwtService.toPrincipal(jwt);
    }
}
