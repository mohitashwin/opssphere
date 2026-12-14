package com.opssphere.sla;

import com.opssphere.audit.AuditService;
import com.opssphere.audit.event.AuditEvent;
import com.opssphere.incident.IncidentPriority;
import com.opssphere.incident.IncidentRepository;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * Scheduler failure isolation and recovery. The failure is injected at the
 * audit write that happens after a successful insert inside the same
 * transaction: the transaction rolls back (no partial breach row), the
 * scheduler's per-incident catch keeps the sweep alive, and the next sweep
 * retries the same incident idempotently.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SlaMonitorFailureTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String ENGINEER = "engineer1@opssphere.local";
    private static final AtomicBoolean AUDIT_FAILURE = new AtomicBoolean(false);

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

    @MockitoBean
    private AuditService auditService;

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
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Software");
        AUDIT_FAILURE.set(false);

        // When the switch is on, the audit write fails after the breach
        // insert, rolling the per-incident transaction back.
        doAnswer(invocation -> {
            if (AUDIT_FAILURE.get()) {
                throw new org.springframework.dao.TransientDataAccessResourceException(
                        "simulated audit write failure");
            }
            return null;
        }).when(auditService).record(any(AuditEvent.class));
    }

    @AfterEach
    void cleanup() {
        AUDIT_FAILURE.set(false);
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        created.all().clear();
    }

    @Test
    void sweepSurvivesFailureAndNextSweepRecovers() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Recovery after failed sweep", IncidentPriority.HIGH, categoryId);
        created.add(view);
        long incidentId = incidentRepository.findByTicketNumber(view.ticket()).orElseThrow().getId();
        transactionTemplate.executeWithoutResult(s -> {
            var incident = incidentRepository.findByTicketNumber(view.ticket()).orElseThrow();
            incident.setSlaDeadline(Instant.now().minus(Duration.ofMinutes(7)));
            incidentRepository.save(incident);
        });

        // Sweep 1: audit write fails -> transaction rolls back -> no breach
        // row, no exception escaping the sweep.
        AUDIT_FAILURE.set(true);
        int duringFailure = scheduler.monitorOnce();
        assertThat(duringFailure).isZero();
        assertThat(slaBreachRepository.countByIncidentId(incidentId)).isZero();

        // Sweep 2: transient failure gone -> the same incident is recorded
        // exactly once (idempotent insert).
        AUDIT_FAILURE.set(false);
        int afterRecovery = scheduler.monitorOnce();
        assertThat(afterRecovery).isGreaterThanOrEqualTo(1);
        assertThat(slaBreachRepository.countByIncidentId(incidentId)).isEqualTo(1);
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
