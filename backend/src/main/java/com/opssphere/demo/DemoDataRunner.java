package com.opssphere.demo;

import com.opssphere.audit.AuditActions;
import com.opssphere.audit.AuditService;
import com.opssphere.audit.event.AuditEvent;
import com.opssphere.incident.*;
import com.opssphere.sla.SlaBreach;
import com.opssphere.sla.SlaBreachKind;
import com.opssphere.sla.SlaBreachRepository;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Optional, development-only synthetic dataset (never enabled by default —
 * requires opssphere.demo-data.enabled=true).
 *
 * Reproducible and safe to rerun: every fixture carries a deterministic
 * INC-DEMO-* ticket number and is skipped when it already exists, so a
 * rerun inserts only what is missing and never duplicates records.
 * Direct entity inserts are used deliberately: demo rows are backdated
 * snapshots, not workflow transitions.
 */
@Component
@ConditionalOnProperty(name = "opssphere.demo-data.enabled", havingValue = "true")
public class DemoDataRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataRunner.class);

    /** status, priority, ageDays, assignee, breached */
    private record Fixture(
            String ticket,
            String title,
            String status,
            String priority,
            String category,
            int ageDays,
            String assigneeEmail,   // null = unassigned (OPEN)
            String reporterEmail,
            boolean breached,
            boolean reopenedCycle) {
    }

    private static final List<Fixture> FIXTURES = List.of(
            // OPEN
            new Fixture("INC-DEMO-0001", "Wi-Fi drops in building B lobby", "OPEN", "HIGH", "Network", 1,
                    null, "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0002", "Printer toner replacement request", "OPEN", "LOW", "Hardware", 3,
                    null, "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0003", "CRM export fails with timeout", "OPEN", "CRITICAL", "Software", 2,
                    null, "admin@opssphere.local", true, false),
            new Fixture("INC-DEMO-0004", "Shared mailbox permissions missing", "OPEN", "MEDIUM", "Email", 5,
                    null, "employee1@opssphere.local", false, false),
            // ASSIGNED
            new Fixture("INC-DEMO-0005", "Laptop battery not charging", "ASSIGNED", "MEDIUM", "Hardware", 2,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0006", "VPN client crashes on connect", "ASSIGNED", "HIGH", "Software", 1,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0007", "New starter needs AD account", "ASSIGNED", "MEDIUM", "Access & Accounts", 4,
                    "engineer1@opssphere.local", "admin@opssphere.local", false, false),
            new Fixture("INC-DEMO-0008", "Meeting room screen has no audio", "ASSIGNED", "LOW", "Hardware", 6,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            // IN_PROGRESS
            new Fixture("INC-DEMO-0009", "File server volume at 95% capacity", "IN_PROGRESS", "CRITICAL", "Hardware", 1,
                    "engineer1@opssphere.local", "admin@opssphere.local", true, false),
            new Fixture("INC-DEMO-0010", "Slow report generation in ERP", "IN_PROGRESS", "HIGH", "Software", 3,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0011", "Phishing email reported by finance", "IN_PROGRESS", "CRITICAL", "Other", 2,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0012", "Reopened: recurring Outlook crash", "IN_PROGRESS", "HIGH", "Email", 8,
                    "engineer1@opssphere.local", "employee1@opssphere.local", true, true),
            // RESOLVED (4 on time, 2 late/breached)
            new Fixture("INC-DEMO-0013", "Replace broken keyboard", "RESOLVED", "LOW", "Hardware", 4,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0014", "Unlock account after lockout", "RESOLVED", "MEDIUM", "Access & Accounts", 6,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0015", "Email quarantine release", "RESOLVED", "MEDIUM", "Email", 9,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0016", "Docking station not detected", "RESOLVED", "HIGH", "Hardware", 12,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0017", "Database backup failure", "RESOLVED", "CRITICAL", "Software", 15,
                    "engineer1@opssphere.local", "admin@opssphere.local", true, false),
            new Fixture("INC-DEMO-0018", "Firewall rule for vendor portal", "RESOLVED", "HIGH", "Network", 20,
                    "engineer1@opssphere.local", "admin@opssphere.local", true, false),
            // CLOSED
            new Fixture("INC-DEMO-0019", "Install design software licence", "CLOSED", "MEDIUM", "Software", 10,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0020", "Conference phone firmware update", "CLOSED", "LOW", "Hardware", 18,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0021", "Migrated shared calendar", "CLOSED", "MEDIUM", "Email", 25,
                    "engineer1@opssphere.local", "admin@opssphere.local", false, false),
            new Fixture("INC-DEMO-0022", "Recovered deleted project files", "CLOSED", "HIGH", "Other", 28,
                    "engineer1@opssphere.local", "employee1@opssphere.local", true, false),
            new Fixture("INC-DEMO-0023", "Switch port re-enabled", "CLOSED", "MEDIUM", "Network", 13,
                    "engineer1@opssphere.local", "employee1@opssphere.local", false, false),
            new Fixture("INC-DEMO-0024", "Laptop imaging for lab", "CLOSED", "LOW", "Hardware", 27,
                    "engineer1@opssphere.local", "admin@opssphere.local", false, false));

    private final IncidentRepository incidentRepository;
    private final CategoryRepository categoryRepository;
    private final SlaPolicyRepository slaPolicyRepository;
    private final UserRepository userRepository;
    private final CommentRepository commentRepository;
    private final IncidentHistoryRepository historyRepository;
    private final SlaBreachRepository slaBreachRepository;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final String environment;

    public DemoDataRunner(
            IncidentRepository incidentRepository,
            CategoryRepository categoryRepository,
            SlaPolicyRepository slaPolicyRepository,
            UserRepository userRepository,
            CommentRepository commentRepository,
            IncidentHistoryRepository historyRepository,
            SlaBreachRepository slaBreachRepository,
            AuditService auditService,
            TransactionTemplate transactionTemplate,
            @org.springframework.beans.factory.annotation.Value("${opssphere.env:development}") String environment) {
        this.incidentRepository = incidentRepository;
        this.categoryRepository = categoryRepository;
        this.slaPolicyRepository = slaPolicyRepository;
        this.userRepository = userRepository;
        this.commentRepository = commentRepository;
        this.historyRepository = historyRepository;
        this.slaBreachRepository = slaBreachRepository;
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        if ("production".equalsIgnoreCase(environment)) {
            log.warn("Demo dataset disabled: opssphere.env=production overrides "
                    + "opssphere.demo-data.enabled (Phase 7 production guard)");
            return;
        }
        Integer created = transactionTemplate.execute(status -> {
            int inserted = 0;
            for (Fixture fixture : FIXTURES) {
                if (incidentRepository.existsByTicketNumber(fixture.ticket())) {
                    continue;
                }
                insertFixture(fixture);
                inserted++;
            }
            if (inserted > 0) {
                auditService.record(AuditEvent.system(
                        AuditActions.DEMO_DATA_CREATED, "INCIDENT", null,
                        "Seeded " + inserted + " demo incidents (development dataset)"));
            }
            return inserted;
        });
        log.info("Demo dataset: {} incident(s) created, {} already present",
                created, FIXTURES.size() - created);
    }

    private void insertFixture(Fixture fixture) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant createdAt = now.minus(fixture.ageDays(), ChronoUnit.DAYS);
        User reporter = requireUser(fixture.reporterEmail());
        User assignee = fixture.assigneeEmail() == null ? null : requireUser(fixture.assigneeEmail());
        Category category = categoryRepository.findByNameAndActiveTrue(fixture.category())
                .orElseThrow(() -> new IllegalStateException("Missing category " + fixture.category()));
        IncidentPriority priority = IncidentPriority.valueOf(fixture.priority());
        SlaPolicy policy = slaPolicyRepository.findByPriorityAndActiveTrue(priority)
                .orElseThrow(() -> new IllegalStateException("Missing SLA policy for " + priority));
        Instant deadline = createdAt.plus(Duration.ofMinutes(policy.getResolutionMinutes()));
        IncidentStatus status = IncidentStatus.valueOf(fixture.status());

        Incident incident = new Incident(
                fixture.ticket(),
                fixture.title(),
                "Synthetic demo incident created by the development dataset ("
                        + fixture.category() + ", " + fixture.priority() + ").",
                status,
                priority,
                category,
                reporter,
                policy,
                deadline,
                deadline);
        incident.setAssignee(assignee);
        incident.setCreatedAt(createdAt);
        incident.setUpdatedAt(createdAt);

        // Resolution/close timestamps for finished fixtures (age - 1 day).
        if (status == IncidentStatus.RESOLVED || status == IncidentStatus.CLOSED) {
            incident.setResolvedAt(createdAt.plus(1, ChronoUnit.DAYS)
                    .plus(Duration.ofMinutes(policy.getResolutionMinutes() / 2L)));
            if (fixture.breached()) {
                incident.setResolvedAt(deadline.plus(Duration.ofMinutes(45)));
            }
        }
        if (status == IncidentStatus.CLOSED) {
            incident.setClosedAt(incident.getResolvedAt().plus(Duration.ofHours(2)));
        }
        if (fixture.reopenedCycle()) {
            // Second SLA window: shifted deadline, cycle 2, prior breach kept.
            incident.setSlaCycle(2);
            incident.setSlaDeadline(deadline.plus(Duration.ofDays(6)));
        }

        Incident saved = incidentRepository.saveAndFlush(incident);
        historyRepository.save(new IncidentHistory(
                saved, reporter, "CREATE", null, IncidentStatus.OPEN,
                "Demo incident seeded (age " + fixture.ageDays() + "d)"));

        if (fixture.breached()) {
            int cycle = fixture.reopenedCycle() ? 1 : saved.getSlaCycle();
            slaBreachRepository.insertIfAbsent(
                    saved.getId(), cycle,
                    fixture.reopenedCycle() || status == IncidentStatus.RESOLVED
                            ? SlaBreachKind.RESOLVED_LATE.name()
                            : SlaBreachKind.OVERDUE_ACTIVE.name(),
                    fixture.reopenedCycle() ? createdAt.plus(1, ChronoUnit.DAYS) : now,
                    fixture.reopenedCycle() ? deadline : saved.getSlaDeadline());
        }

        // A couple of comments so detail pages are not empty.
        if (fixture.ticket().equals("INC-DEMO-0009") || fixture.ticket().equals("INC-DEMO-0013")) {
            commentRepository.save(new Comment(
                    saved, assignee != null ? assignee : reporter,
                    "Synthetic demo note: initial triage completed.", CommentKind.NOTE));
        }
    }

    private User requireUser(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new IllegalStateException("Missing demo user " + email));
    }
}
