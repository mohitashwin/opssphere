package com.opssphere.sla;

import com.opssphere.incident.*;
import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.support.IncidentTestSupport;
import com.opssphere.support.IncidentTestSupport.IncidentView;
import com.opssphere.support.IncidentTestSupport.TicketLog;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Persistent SLA breach events: boundaries, late resolution recorded before
 * the scheduler runs, duplicate prevention, concurrent sweeps, recovery and
 * multi-cycle historical preservation (Phase 6).
 */
@SpringBootTest
@AutoConfigureMockMvc
class SlaBreachTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String ENGINEER = "engineer1@opssphere.local";

    @Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private IncidentRepository incidentRepository;
    @Autowired
    private SlaBreachRepository slaBreachRepository;
    @Autowired
    private SlaMonitorScheduler scheduler;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private com.opssphere.audit.AuditLogRepository auditLogRepository;

    private String adminToken;
    private String engineerToken;
    private long engineerId;
    private long categoryId;
    private final TicketLog created = new TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = token(ADMIN);
        engineerToken = token(ENGINEER);
        engineerId = userRepository.findByEmail(ENGINEER).orElseThrow().getId();
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Hardware");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        created.all().clear();
    }

    @Test
    void resolutionAfterDeadlineIsRecordedEvenWithoutScheduler() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Late resolve before scheduler", IncidentPriority.HIGH, categoryId);
        created.add(view);
        rewindDeadline(view.ticket(), Duration.ofMinutes(30));

        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "ASSIGNED", engineerId, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "IN_PROGRESS", null, null, versionOf(view.ticket()));
        // T4 happens now; deadline was 30 minutes ago — no scheduler call at all.
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "RESOLVED", null, "Fixed after deadline", versionOf(view.ticket()));

        List<SlaBreach> breaches = slaBreachRepository.findByIncidentIdOrderByCycle(idOf(view.ticket()));
        assertThat(breaches).hasSize(1);
        assertThat(breaches.get(0).getBreachKind()).isEqualTo(SlaBreachKind.RESOLVED_LATE);
        assertThat(breaches.get(0).getCycle()).isEqualTo(1);
        assertThat(breaches.get(0).getDetectedAt()).isNotNull();
        assertThat(breaches.get(0).getDeadlineAt()).isBefore(Instant.now());
    }

    @Test
    void onTimeResolutionCreatesNoBreach() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "On-time resolve", IncidentPriority.CRITICAL, categoryId);
        created.add(view);

        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "ASSIGNED", engineerId, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "IN_PROGRESS", null, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "RESOLVED", null, "Resolved within SLA", versionOf(view.ticket()));

        assertThat(slaBreachRepository.countByIncidentId(idOf(view.ticket()))).isZero();
    }

    @Test
    void schedulerDetectsOverdueAndIsIdempotent() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Scheduler overdue detection", IncidentPriority.MEDIUM, categoryId);
        created.add(view);
        rewindDeadline(view.ticket(), Duration.ofMinutes(5));

        int first = scheduler.monitorOnce();
        assertThat(first).isGreaterThanOrEqualTo(1);
        List<SlaBreach> breaches = slaBreachRepository.findByIncidentIdOrderByCycle(idOf(view.ticket()));
        assertThat(breaches).hasSize(1);
        assertThat(breaches.get(0).getBreachKind()).isEqualTo(SlaBreachKind.OVERDUE_ACTIVE);

        int second = scheduler.monitorOnce();
        assertThat(second).isZero();
        assertThat(slaBreachRepository.countByIncidentId(idOf(view.ticket()))).isEqualTo(1);

        // Scope by entity id: every test incident shares the generated ticket
        // number (cleanup resets the counter) and audit rows accumulate.
        long incidentId = idOf(view.ticket());
        long auditRows = auditLogRepository.findAll().stream()
                .filter(a -> "SLA_BREACHED".equals(a.getAction()))
                .filter(a -> a.getEntityId() != null && a.getEntityId() == incidentId)
                .count();
        assertThat(auditRows).isEqualTo(1);
    }

    @Test
    void concurrentSchedulerSweepsRecordExactlyOneRow() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Concurrent scheduler sweep", IncidentPriority.LOW, categoryId);
        created.add(view);
        rewindDeadline(view.ticket(), Duration.ofMinutes(9));

        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> sweep = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return scheduler.monitorOnce();
            };
            Future<Integer> a = pool.submit(sweep);
            Future<Integer> b = pool.submit(sweep);
            int total = a.get(30, TimeUnit.SECONDS) + b.get(30, TimeUnit.SECONDS);
            // Idempotency: the duplicate insert is rejected by the DB, so the
            // two sweeps together may record at most one new row for this run.
            assertThat(total).isBetween(1, 2);
        } finally {
            pool.shutdownNow();
        }
        assertThat(slaBreachRepository.countByIncidentId(idOf(view.ticket()))).isEqualTo(1);
    }

    @Test
    void schedulerBreachAndLateResolutionDoNotDuplicate() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Scheduler then late resolve", IncidentPriority.HIGH, categoryId);
        created.add(view);
        rewindDeadline(view.ticket(), Duration.ofMinutes(45));

        scheduler.monitorOnce();
        assertThat(slaBreachRepository.countByIncidentId(idOf(view.ticket()))).isEqualTo(1);

        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "ASSIGNED", engineerId, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "IN_PROGRESS", null, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "RESOLVED", null, "Late but already recorded", versionOf(view.ticket()));

        // T4's ON CONFLICT DO NOTHING must not add a second row.
        assertThat(slaBreachRepository.countByIncidentId(idOf(view.ticket()))).isEqualTo(1);
        assertThat(slaBreachRepository.findByIncidentIdOrderByCycle(idOf(view.ticket())).get(0)
                .getBreachKind()).isEqualTo(SlaBreachKind.OVERDUE_ACTIVE);
    }

    @Test
    void multipleReopenCyclesKeepHistoricalBreaches() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Two breach cycles", IncidentPriority.MEDIUM, categoryId);
        created.add(view);
        long originalDeadlineMillis = incidentRepository
                .findByTicketNumber(view.ticket()).orElseThrow().getOriginalSlaDeadline().toEpochMilli();

        // Cycle 1: overdue, resolved late.
        rewindDeadline(view.ticket(), Duration.ofMinutes(60));
        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "ASSIGNED", engineerId, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "IN_PROGRESS", null, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "RESOLVED", null, "First late resolution", versionOf(view.ticket()));
        assertThat(slaBreachRepository.countByIncidentId(idOf(view.ticket()))).isEqualTo(1);

        // T5 reopen: cycle 2, deadline shifted (FR-S7), original immutable.
        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "IN_PROGRESS", null, null, versionOf(view.ticket()));
        Incident reopened = incidentRepository.findByTicketNumber(view.ticket()).orElseThrow();
        assertThat(reopened.getSlaCycle()).isEqualTo(2);
        assertThat(reopened.getOriginalSlaDeadline().toEpochMilli()).isEqualTo(originalDeadlineMillis);

        // Cycle 2 also breaches (deadline still in the past after the shift).
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "RESOLVED", null, "Second late resolution", versionOf(view.ticket()));
        List<SlaBreach> breaches = slaBreachRepository.findByIncidentIdOrderByCycle(idOf(view.ticket()));
        assertThat(breaches).hasSize(2);
        assertThat(breaches.get(0).getCycle()).isEqualTo(1);
        assertThat(breaches.get(1).getCycle()).isEqualTo(2);
        // Historical row from cycle 1 was never rewritten or deleted.
        assertThat(breaches.get(0).getBreachKind()).isEqualTo(SlaBreachKind.RESOLVED_LATE);
    }

    @Test
    void reopenFromClosedIncrementsCycle() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Closed reopen cycle", IncidentPriority.LOW, categoryId);
        created.add(view);

        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "ASSIGNED", engineerId, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "IN_PROGRESS", null, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, engineerToken, view.ticket(),
                "RESOLVED", null, "Done", versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "CLOSED", null, null, versionOf(view.ticket()));
        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "OPEN", null, null, versionOf(view.ticket()));

        Incident after = incidentRepository.findByTicketNumber(view.ticket()).orElseThrow();
        assertThat(after.getSlaCycle()).isEqualTo(2);
        assertThat(after.getStatus()).isEqualTo(IncidentStatus.OPEN);
    }

    @Test
    void breachEndpointIsVisibleToAdmin() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Breach list visibility", IncidentPriority.HIGH, categoryId);
        created.add(view);
        rewindDeadline(view.ticket(), Duration.ofMinutes(3));
        scheduler.monitorOnce();

        mockMvc.perform(get("/api/analytics/breached")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", "2000-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.ticketNumber == '" + view.ticket() + "')]").exists());
    }

    // ------------------------------------------------------------- helpers

    private void rewindDeadline(String ticket, Duration by) {
        transactionTemplate.executeWithoutResult(s -> {
            Incident incident = incidentRepository.findByTicketNumber(ticket).orElseThrow();
            incident.setSlaDeadline(Instant.now().minus(by));
            incidentRepository.save(incident);
        });
    }

    private long idOf(String ticket) {
        return incidentRepository.findByTicketNumber(ticket).orElseThrow().getId();
    }

    private long versionOf(String ticket) {
        return incidentRepository.findByTicketNumber(ticket).orElseThrow().getVersion();
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
