package com.opssphere.incident;

import com.opssphere.audit.AuditActions;
import com.opssphere.audit.AuditService;
import com.opssphere.audit.event.AuditEvent;
import com.opssphere.common.dto.PageResponse;
import com.opssphere.common.exception.ApiError;
import com.opssphere.common.exception.ApiException;
import com.opssphere.incident.dto.*;
import com.opssphere.incident.workflow.IncidentStateMachine;
import com.opssphere.security.UserPrincipal;
import com.opssphere.sla.SlaBreachKind;
import com.opssphere.sla.SlaBreachRepository;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Incident lifecycle, SLA foundation and visibility scoping (Phase 4).
 *
 * Layering: the state machine validates pair legality only; this service owns
 * actor/condition rules (403 wrong actor, 400 missing conditions, 409 wrong
 * state), visibility (out-of-scope → 404) and SLA reopen shifting (FR-S7).
 */
@Service
public class IncidentService {

    private static final Set<IncidentStatus> EDITABLE_STATUSES =
            Set.of(IncidentStatus.OPEN, IncidentStatus.ASSIGNED, IncidentStatus.IN_PROGRESS);
    private static final Set<String> ASSIGNABLE_ROLES = Set.of("ENGINEER", "ADMIN");
    private static final int TICKET_GENERATION_ATTEMPTS = 3;
    private static final Set<String> SORT_FIELDS =
            Set.of("CREATED", "UPDATED", "SLA_DEADLINE", "TICKET", "PRIORITY");

    private final IncidentRepository incidentRepository;
    private final CategoryRepository categoryRepository;
    private final SlaPolicyRepository slaPolicyRepository;
    private final CommentRepository commentRepository;
    private final IncidentHistoryRepository historyRepository;
    private final UserRepository userRepository;
    private final IncidentStateMachine stateMachine;
    private final TicketNumberGenerator ticketNumberGenerator;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final Duration reopenWindow;
    private final AuditService auditService;
    private final SlaBreachRepository slaBreachRepository;
    private final io.micrometer.core.instrument.MeterRegistry meterRegistry;

    public IncidentService(
            IncidentRepository incidentRepository,
            CategoryRepository categoryRepository,
            SlaPolicyRepository slaPolicyRepository,
            CommentRepository commentRepository,
            IncidentHistoryRepository historyRepository,
            UserRepository userRepository,
            IncidentStateMachine stateMachine,
            TicketNumberGenerator ticketNumberGenerator,
            TransactionTemplate transactionTemplate,
            Clock clock,
            AuditService auditService,
            SlaBreachRepository slaBreachRepository,
            io.micrometer.core.instrument.MeterRegistry meterRegistry,
            @org.springframework.beans.factory.annotation.Value(
                    "${opssphere.incident.reopen-window-hours:72}") long reopenWindowHours) {
        this.incidentRepository = incidentRepository;
        this.categoryRepository = categoryRepository;
        this.slaPolicyRepository = slaPolicyRepository;
        this.commentRepository = commentRepository;
        this.historyRepository = historyRepository;
        this.userRepository = userRepository;
        this.stateMachine = stateMachine;
        this.ticketNumberGenerator = ticketNumberGenerator;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
        this.auditService = auditService;
        this.slaBreachRepository = slaBreachRepository;
        this.meterRegistry = meterRegistry;
        this.reopenWindow = Duration.ofHours(reopenWindowHours);
    }

    // ---------------------------------------------------------------- create

    /**
     * Deliberately NOT @Transactional: each ticket-generation attempt runs in
     * its own transaction (transactionTemplate) so a unique-constraint
     * violation rolls back cleanly and the next attempt can re-count.
     */
    public IncidentDetail create(CreateIncidentRequest request, UserPrincipal principal) {
        Category category = requireActiveCategory(request.categoryId());
        SlaPolicy slaPolicy = slaPolicyRepository
                .findByPriorityAndActiveTrue(request.priority())
                .orElseThrow(() -> ApiException.badRequest(
                        "SLA_POLICY_UNAVAILABLE",
                        "No active SLA policy for priority " + request.priority()));
        User reporter = userRepository.findById(principal.id())
                .orElseThrow(() -> ApiException.notFound("User not found"));

        for (int attempt = 0; attempt < TICKET_GENERATION_ATTEMPTS; attempt++) {
            try {
                IncidentDetail created = transactionTemplate.execute(status -> {
                    Instant now = clock.instant();
                    Instant slaDeadline = now.plus(Duration.ofMinutes(slaPolicy.getResolutionMinutes()));
                    String ticket = ticketNumberGenerator.next();
                    Incident incident = incidentRepository.saveAndFlush(new Incident(
                            ticket,
                            request.title().trim(),
                            request.description().trim(),
                            IncidentStatus.OPEN,
                            request.priority(),
                            category,
                            reporter,
                            slaPolicy,
                            slaDeadline,
                            slaDeadline));
                    history(incident, principal, "CREATE", null, IncidentStatus.OPEN,
                            "Incident reported by " + fullName(reporter));
                    auditService.record(new AuditEvent(
                            principal.id(), AuditActions.INCIDENT_CREATED, "INCIDENT", incident.getId(),
                            "Created " + ticket + " (" + request.priority() + "): "
                                    + request.title().trim(), null));
                    return detail(incident, principal);
                });
                // Counted only after the transaction committed (Phase 7 metrics).
                meterRegistry.counter("opssphere.incident.created",
                        "priority", request.priority().name()).increment();
                return created;
            } catch (DataIntegrityViolationException e) {
                // unique-constraint race on ticket_number — retry with a fresh count
            }
        }
        throw new ApiException(
                org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
                "TICKET_GENERATION_FAILED",
                "Could not allocate a unique ticket number after "
                        + TICKET_GENERATION_ATTEMPTS + " attempts",
                null);
    }

    // ------------------------------------------------------------------ read

    @Transactional(readOnly = true)
    public IncidentDetail get(String ticketNumber, UserPrincipal principal) {
        Incident incident = requireVisible(ticketNumber, principal);
        return detail(incident, principal);
    }

    @Transactional(readOnly = true)
    public PageResponse<IncidentSummary> list(
            String search,
            IncidentStatus status,
            IncidentPriority priority,
            Long categoryId,
            Long assigneeId,
            Long reporterId,
            String sort,
            boolean asc,
            int page,
            int size,
            UserPrincipal principal) {

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        String sortField = sort == null || sort.isBlank()
                ? "CREATED"
                : sort.trim().toUpperCase(Locale.ROOT);
        if (!SORT_FIELDS.contains(sortField)) {
            throw ApiException.badRequest("INVALID_SORT", "Unsupported sort field: " + sort);
        }

        Long scopeAssignee;
        Long scopeReporter;
        if (principal.roles().contains("ADMIN")) {
            scopeAssignee = null;
            scopeReporter = null;
        } else if (principal.roles().contains("ENGINEER")) {
            scopeAssignee = principal.id();
            scopeReporter = principal.id();
        } else {
            scopeAssignee = null;
            scopeReporter = principal.id();
        }

        Page<IncidentSummary> result = incidentRepository.search(
                search, status, priority, categoryId, assigneeId, reporterId,
                scopeAssignee, scopeReporter, sortField, asc,
                PageRequest.of(safePage, safeSize));
        return PageResponse.from(result);
    }

    @Transactional(readOnly = true)
    public List<HistoryResponse> history(String ticketNumber, UserPrincipal principal) {
        Incident incident = requireVisible(ticketNumber, principal);
        return historyRepository.findByIncidentId(incident.getId()).stream()
                .map(h -> new HistoryResponse(
                        h.getId(),
                        h.getAction(),
                        h.getActor() != null ? h.getActor().getId() : null,
                        h.getActor() != null ? fullName(h.getActor()) : null,
                        h.getFromStatus() != null ? h.getFromStatus().name() : null,
                        h.getToStatus() != null ? h.getToStatus().name() : null,
                        h.getDetails(),
                        h.getCreatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<CommentResponse> comments(String ticketNumber, UserPrincipal principal) {
        Incident incident = requireVisible(ticketNumber, principal);
        boolean seeInternal = principal.roles().contains("ADMIN")
                || principal.roles().contains("ENGINEER");
        List<Comment> comments = seeInternal
                ? commentRepository.findByIncidentIdOrderByCreatedAt(incident.getId())
                : commentRepository.findByIncidentIdAndKind(incident.getId(), CommentKind.NOTE);
        return comments.stream()
                .map(c -> new CommentResponse(
                        c.getId(),
                        c.getAuthor().getId(),
                        fullName(c.getAuthor()),
                        c.getKind().name(),
                        c.getBody(),
                        c.getCreatedAt()))
                .toList();
    }

    // ---------------------------------------------------------------- update

    @Transactional
    public IncidentDetail update(String ticketNumber, UpdateIncidentRequest request, UserPrincipal principal) {
        Incident incident = requireVisible(ticketNumber, principal);
        requireEditableBy(incident, principal);
        requireExpectedVersion(incident, request.expectedVersion());

        List<String> changed = new ArrayList<>();
        if (request.title() != null && !request.title().isBlank()
                && !request.title().trim().equals(incident.getTitle())) {
            incident.setTitle(request.title().trim());
            changed.add("title");
        }
        if (request.description() != null && !request.description().isBlank()
                && !request.description().trim().equals(incident.getDescription())) {
            incident.setDescription(request.description().trim());
            changed.add("description");
        }
        if (request.priority() != null && request.priority() != incident.getPriority()) {
            // Priority change does NOT re-snapshot the SLA (FR-S6: deadline is
            // fixed at creation time; policy edits/priority edits never move it).
            incident.setPriority(request.priority());
            changed.add("priority");
        }
        if (request.categoryId() != null && !request.categoryId().equals(incident.getCategory().getId())) {
            incident.setCategory(requireActiveCategory(request.categoryId()));
            changed.add("category");
        }
        if (changed.isEmpty()) {
            return detail(incident, principal);
        }
        history(incident, principal, "UPDATE", incident.getStatus(), incident.getStatus(),
                "Updated: " + String.join(", ", changed));
        Incident saved = incidentRepository.save(incident);
        auditService.record(new AuditEvent(
                principal.id(), AuditActions.INCIDENT_UPDATED, "INCIDENT", saved.getId(),
                "Updated " + saved.getTicketNumber() + ": " + String.join(", ", changed), null));
        return detail(saved, principal);
    }

    // ---------------------------------------------------------------- assign

    @Transactional
    public IncidentDetail assign(String ticketNumber, AssigneeRequest request, UserPrincipal principal) {
        requireRole(principal, "ADMIN");
        Incident incident = requireVisible(ticketNumber, principal);
        requireExpectedVersion(incident, request.expectedVersion());

        Long targetId = request.assigneeId();
        String auditDetails;
        switch (incident.getStatus()) {
            case OPEN -> {
                if (targetId == null) {
                    throw ApiException.badRequest("INVALID_ASSIGNEE",
                            "assigneeId is required to assign an OPEN incident");
                }
                User assignee = requireAssignable(targetId);
                incident.setAssignee(assignee);
                incident.setStatus(IncidentStatus.ASSIGNED);
                auditDetails = "Assigned " + incident.getTicketNumber() + " to " + fullName(assignee);
                history(incident, principal, "ASSIGN", IncidentStatus.OPEN, IncidentStatus.ASSIGNED,
                        "Assigned to " + fullName(assignee));
            }
            case ASSIGNED -> {
                if (targetId == null) {
                    User previous = incident.getAssignee();
                    incident.setAssignee(null);
                    incident.setStatus(IncidentStatus.OPEN);
                    auditDetails = "Unassigned " + incident.getTicketNumber()
                            + (previous != null ? " (was " + fullName(previous) + ")" : "");
                    history(incident, principal, "ASSIGN", IncidentStatus.ASSIGNED, IncidentStatus.OPEN,
                            "Unassigned" + (previous != null ? " (was " + fullName(previous) + ")" : ""));
                } else {
                    User assignee = requireAssignable(targetId);
                    User previous = incident.getAssignee();
                    incident.setAssignee(assignee);
                    incident.setStatus(IncidentStatus.ASSIGNED);
                    auditDetails = "Reassigned " + incident.getTicketNumber()
                            + " to " + fullName(assignee);
                    history(incident, principal, "ASSIGN", IncidentStatus.ASSIGNED, IncidentStatus.ASSIGNED,
                            "Reassigned from "
                                    + (previous != null ? fullName(previous) : "nobody")
                                    + " to " + fullName(assignee));
                }
            }
            default -> throw ApiException.conflict("INVALID_TRANSITION",
                    "Cannot change assignee while status is " + incident.getStatus());
        }
        Incident saved = incidentRepository.save(incident);
        auditService.record(new AuditEvent(
                principal.id(), AuditActions.INCIDENT_ASSIGNED, "INCIDENT", saved.getId(),
                auditDetails, null));
        return detail(saved, principal);
    }

    // ----------------------------------------------------------- transition

    @Transactional
    public IncidentDetail transition(String ticketNumber, TransitionRequest request, UserPrincipal principal) {
        Incident incident = requireVisible(ticketNumber, principal);
        requireExpectedVersion(incident, request.expectedVersion());

        IncidentStatus to = parseStatus(request.to());
        IncidentStatus from = incident.getStatus();

        stateMachine.validate(from, to)
                .ifPresent(reason -> {
                    throw ApiException.conflict("INVALID_TRANSITION",
                            "Transition " + from + " -> " + to + " is not allowed");
                });

        Instant now = clock.instant();
        String details = null;

        switch (from) {
            case OPEN -> { // T1
                requireRole(principal, "ADMIN");
                User assignee = requireAssignable(request.assigneeId());
                incident.setAssignee(assignee);
                details = "Assigned to " + fullName(assignee);
            }
            case ASSIGNED -> { // T2 (to OPEN) or T3 (to IN_PROGRESS)
                if (to == IncidentStatus.OPEN) {
                    requireRole(principal, "ADMIN");
                    incident.setAssignee(null);
                    details = "Unassigned";
                } else {
                    requireAssigneeActor(incident, principal);
                    details = "Work started";
                }
            }
            case IN_PROGRESS -> { // T4
                requireAssigneeActor(incident, principal);
                String note = request.resolutionNote() == null
                        ? ""
                        : request.resolutionNote().trim();
                if (note.isEmpty()) {
                    throw ApiException.badRequest(
                            "VALIDATION_ERROR",
                            "resolutionNote is required to resolve an incident",
                            List.of(new ApiError.FieldError("resolutionNote", "is required")));
                }
                incident.setResolvedAt(now);
                details = "Resolution: " + note;
                // FR-S5: a resolution after the effective deadline is a breach
                // immediately — recorded here so it exists even if the
                // scheduler has not run (UNIQUE constraint keeps it singular).
                if (now.isAfter(incident.getSlaDeadline())) {
                    int recorded = slaBreachRepository.insertIfAbsent(
                            incident.getId(), incident.getSlaCycle(),
                            SlaBreachKind.RESOLVED_LATE.name(), now, incident.getSlaDeadline());
                    if (recorded > 0) {
                        auditService.record(AuditEvent.system(
                                AuditActions.SLA_BREACHED, "INCIDENT", incident.getId(),
                                "SLA breached (resolved late) on " + incident.getTicketNumber()
                                        + " cycle " + incident.getSlaCycle()
                                        + "; deadline was " + incident.getSlaDeadline()));
                        meterRegistry.counter("opssphere.sla.breaches",
                                "kind", SlaBreachKind.RESOLVED_LATE.name()).increment();
                    }
                }
            }
            case RESOLVED -> { // T5 (reopen) or T6 (close)
                if (to == IncidentStatus.IN_PROGRESS) {
                    requireReopenActor(incident, principal, now);
                    Instant reference = incident.getResolvedAt();
                    if (reference != null) {
                        // FR-S7: resolved time must not consume the SLA window.
                        incident.setSlaDeadline(
                                incident.getSlaDeadline().plus(Duration.between(reference, now)));
                    }
                    incident.setResolvedAt(null);
                    incident.setSlaCycle(incident.getSlaCycle() + 1);
                    details = "Reopened after resolution; SLA deadline shifted by "
                            + (reference != null ? Duration.between(reference, now).toMinutes() : 0)
                            + " minutes; now cycle " + incident.getSlaCycle();
                } else {
                    requireRole(principal, "ADMIN");
                    incident.setClosedAt(now);
                    details = "Closed by administrator";
                }
            }
            case CLOSED -> { // T7
                requireRole(principal, "ADMIN");
                Instant reference = incident.getResolvedAt() != null
                        ? incident.getResolvedAt()
                        : incident.getClosedAt();
                if (reference != null) {
                    incident.setSlaDeadline(
                            incident.getSlaDeadline().plus(Duration.between(reference, now)));
                }
                incident.setResolvedAt(null);
                incident.setClosedAt(null);
                incident.setAssignee(null);
                incident.setSlaCycle(incident.getSlaCycle() + 1);
                details = "Reopened from closed state; assignee cleared; SLA deadline shifted by "
                        + (reference != null ? Duration.between(reference, now).toMinutes() : 0)
                        + " minutes; now cycle " + incident.getSlaCycle();
            }
        }

        incident.setStatus(to);
        history(incident, principal, "STATUS", from, to, details);
        Incident saved = incidentRepository.save(incident);
        auditService.record(new AuditEvent(
                principal.id(), AuditActions.INCIDENT_STATUS_CHANGED, "INCIDENT", saved.getId(),
                saved.getTicketNumber() + ": " + from + " -> " + to
                        + (details != null ? " (" + details + ")" : ""), null));
        if (to == IncidentStatus.RESOLVED) {
            meterRegistry.counter("opssphere.incident.resolved").increment();
        }
        return detail(saved, principal);
    }

    // -------------------------------------------------------------- comments

    @Transactional
    public CommentResponse addComment(String ticketNumber, CommentRequest request, UserPrincipal principal) {
        Incident incident = requireVisible(ticketNumber, principal);
        CommentKind kind = request.kind() == null ? CommentKind.NOTE : request.kind();
        if (kind == CommentKind.TROUBLESHOOTING
                && !principal.roles().contains("ADMIN")
                && !principal.roles().contains("ENGINEER")) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Only ENGINEER/ADMIN can add internal troubleshooting notes");
        }
        User author = userRepository.findById(principal.id())
                .orElseThrow(() -> ApiException.notFound("User not found"));
        Comment comment = commentRepository.save(
                new Comment(incident, author, request.body().trim(), kind));
        auditService.record(new AuditEvent(
                principal.id(), AuditActions.COMMENT_ADDED, "INCIDENT", incident.getId(),
                "Comment (" + kind + ") added to " + incident.getTicketNumber()
                        + " (" + request.body().trim().length() + " chars)", null));
        return new CommentResponse(
                comment.getId(),
                author.getId(),
                fullName(author),
                comment.getKind().name(),
                comment.getBody(),
                comment.getCreatedAt());
    }

    // --------------------------------------------------------------- helpers

    private Incident requireVisible(String ticketNumber, UserPrincipal principal) {
        Incident incident = incidentRepository.findByTicketNumber(ticketNumber)
                .orElseThrow(() -> ApiException.notFound("Incident not found: " + ticketNumber));
        if (canSee(incident, principal)) {
            return incident;
        }
        // Out-of-scope resources are indistinguishable from missing ones (R2/R3).
        throw ApiException.notFound("Incident not found: " + ticketNumber);
    }

    private boolean canSee(Incident incident, UserPrincipal principal) {
        if (principal.roles().contains("ADMIN")) {
            return true;
        }
        long me = principal.id();
        boolean mine = incident.getReporter().getId() == me;
        if (principal.roles().contains("ENGINEER")) {
            return mine || (incident.getAssignee() != null && incident.getAssignee().getId() == me);
        }
        return mine;
    }

    private void requireEditableBy(Incident incident, UserPrincipal principal) {
        boolean reporter = incident.getReporter().getId() == principal.id();
        boolean admin = principal.roles().contains("ADMIN");
        if (!reporter && !admin) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Only the reporter or an administrator can edit this incident");
        }
        if (!EDITABLE_STATUSES.contains(incident.getStatus())) {
            throw ApiException.conflict("INCIDENT_NOT_EDITABLE",
                    "Incident cannot be edited while status is " + incident.getStatus());
        }
    }

    private void requireRole(UserPrincipal principal, String role) {
        if (!principal.roles().contains(role)) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Requires role " + role);
        }
    }

    /** T3/T4: the assigned engineer (or any administrator) may act. */
    private void requireAssigneeActor(Incident incident, UserPrincipal principal) {
        if (principal.roles().contains("ADMIN")) {
            return;
        }
        boolean isAssignee = incident.getAssignee() != null
                && incident.getAssignee().getId() == principal.id();
        if (!isAssignee || !principal.roles().contains("ENGINEER")) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Only the assigned engineer or an administrator may perform this transition");
        }
    }

    /** T5: the reporter inside the reopen window, or an administrator at any time. */
    private void requireReopenActor(Incident incident, UserPrincipal principal, Instant now) {
        if (principal.roles().contains("ADMIN")) {
            return;
        }
        boolean isReporter = incident.getReporter().getId() == principal.id();
        if (!isReporter) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "Only the reporter or an administrator may reopen a resolved incident");
        }
        Instant resolvedAt = incident.getResolvedAt();
        if (resolvedAt == null || now.isAfter(resolvedAt.plus(reopenWindow))) {
            throw ApiException.conflict("REOPEN_WINDOW_EXPIRED",
                    "Reopen window of " + reopenWindow.toHours()
                            + " hours since resolution has expired");
        }
    }

    private User requireAssignable(Long userId) {
        if (userId == null) {
            throw ApiException.badRequest("INVALID_ASSIGNEE", "assigneeId is required");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> ApiException.badRequest("INVALID_ASSIGNEE", "Assignee not found"));
        if (!user.isEnabled()) {
            throw ApiException.badRequest("INVALID_ASSIGNEE", "Assignee is disabled");
        }
        boolean assignable = user.getRoles().stream()
                .anyMatch(r -> ASSIGNABLE_ROLES.contains(r.getName()));
        if (!assignable) {
            throw ApiException.badRequest("INVALID_ASSIGNEE",
                    "Assignee must have the ENGINEER or ADMIN role");
        }
        return user;
    }

    private Category requireActiveCategory(Long categoryId) {
        if (categoryId == null) {
            throw ApiException.badRequest("INVALID_CATEGORY", "categoryId is required");
        }
        return categoryRepository.findById(categoryId)
                .filter(Category::isActive)
                .orElseThrow(() -> ApiException.badRequest(
                        "INVALID_CATEGORY", "Unknown or inactive category: " + categoryId));
    }

    private IncidentStatus parseStatus(String raw) {
        try {
            return IncidentStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw ApiException.badRequest("INVALID_STATUS", "Unknown incident status: " + raw);
        }
    }

    private void requireExpectedVersion(Incident incident, Long expectedVersion) {
        if (expectedVersion != null && !expectedVersion.equals(incident.getVersion())) {
            throw ApiException.conflict("CONFLICT",
                    "Incident was modified by another request; expected version "
                            + expectedVersion + " but was " + incident.getVersion());
        }
    }

    private void history(
            Incident incident,
            UserPrincipal principal,
            String action,
            IncidentStatus from,
            IncidentStatus to,
            String details) {
        User actor = userRepository.findById(principal.id())
                .orElseThrow(() -> ApiException.notFound("User not found"));
        String safeDetails = details != null && details.length() > 1000
                ? details.substring(0, 1000)
                : details;
        historyRepository.save(new IncidentHistory(incident, actor, action, from, to, safeDetails));
    }

    private IncidentDetail detail(Incident incident, UserPrincipal principal) {
        return new IncidentDetail(
                incident.getId(),
                incident.getTicketNumber(),
                incident.getTitle(),
                incident.getDescription(),
                incident.getStatus().name(),
                incident.getPriority().name(),
                incident.getCategory().getId(),
                incident.getCategory().getName(),
                incident.getReporter().getId(),
                fullName(incident.getReporter()),
                incident.getAssignee() != null ? incident.getAssignee().getId() : null,
                incident.getAssignee() != null ? fullName(incident.getAssignee()) : null,
                incident.getSlaPolicy().getId(),
                incident.getSlaPolicy().getResolutionMinutes(),
                incident.getOriginalSlaDeadline(),
                incident.getSlaDeadline(),
                incident.getResolvedAt(),
                incident.getClosedAt(),
                incident.getCreatedAt(),
                incident.getUpdatedAt(),
                incident.getVersion());
    }

    private String fullName(User user) {
        return user.getFirstName() + " " + user.getLastName();
    }
}
