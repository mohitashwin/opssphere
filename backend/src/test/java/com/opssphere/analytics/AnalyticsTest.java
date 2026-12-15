package com.opssphere.analytics;

import com.opssphere.incident.*;
import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.support.IncidentTestSupport;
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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Analytics accuracy against hand-calculated fixtures, role scoping,
 * date-range filtering and empty-range behaviour (FR-D1/FR-D2).
 *
 * Fixtures are backdated to a fixed window (2026-01-10..2026-01-20) so the
 * live demo incident and other tests' data never leak into the assertions.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AnalyticsTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String ENGINEER = "engineer1@opssphere.local";
    private static final String EMPLOYEE = "employee1@opssphere.local";
    private static final String FROM = "2026-01-01";
    private static final String TO = "2026-01-31";

    @Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private IncidentRepository incidentRepository;
    @Autowired
    private CategoryRepository categoryRepository;
    @Autowired
    private SlaPolicyRepository slaPolicyRepository;
    @Autowired
    private com.opssphere.sla.SlaBreachRepository slaBreachRepository;
    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;
    @Autowired
    private TransactionTemplate transactionTemplate;

    private String adminToken;
    private String engineerToken;
    private String employeeToken;
    private long adminId;
    private long engineerId;
    private long employeeId;
    private long hardwareCategoryId;
    private long networkCategoryId;
    private final List<Long> fixtureIds = new java.util.ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = token(ADMIN);
        engineerToken = token(ENGINEER);
        employeeToken = token(EMPLOYEE);
        adminId = userRepository.findByEmail(ADMIN).orElseThrow().getId();
        engineerId = userRepository.findByEmail(ENGINEER).orElseThrow().getId();
        employeeId = userRepository.findByEmail(EMPLOYEE).orElseThrow().getId();
        hardwareCategoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Hardware");
        networkCategoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Network");
    }

    @AfterEach
    void cleanup() {
        transactionTemplate.executeWithoutResult(s ->
                fixtureIds.forEach(id -> incidentRepository.findById(id)
                        .ifPresent(incidentRepository::delete)));
        fixtureIds.clear();
    }

    // ------------------------------------------------------------- accuracy

    @Test
    void summaryMatchesHandCalculatedFixture() throws Exception {
        Instant day = Instant.parse("2026-01-15T09:00:00Z");
        // 1 OPEN CRITICAL (Hardware)
        fixture(seed("fx-open", IncidentStatus.OPEN, IncidentPriority.CRITICAL,
                hardwareCategoryId, adminId, null, day, null, false));
        // 2 RESOLVED on time (HIGH, Network)
        fixture(seed("fx-ok", IncidentStatus.RESOLVED, IncidentPriority.HIGH,
                networkCategoryId, employeeId, engineerId, day,
                day.plus(Duration.ofMinutes(120)), false));
        // 3 RESOLVED late (1500min > MEDIUM policy 1440min) + breach row
        long lateId = seed("fx-late", IncidentStatus.RESOLVED, IncidentPriority.MEDIUM,
                hardwareCategoryId, employeeId, engineerId, day,
                day.plus(Duration.ofMinutes(1500)), true);
        fixture(lateId);
        // 4 ASSIGNED (LOW, Network)
        fixture(seed("fx-assigned", IncidentStatus.ASSIGNED, IncidentPriority.LOW,
                networkCategoryId, employeeId, engineerId, day, null, false));

        // Hand calculation for 2026-01-01..2026-01-31, ADMIN scope:
        // total=4, open(OPEN+ASSIGNED+IN_PROGRESS)=2, resolvedStatus=2,
        // openCritical=1, resolvedInWindow=2, onTime=1, compliance=50.0%,
        // breached=1, avgResolution=((120+1500)/2)=810.0 min.
        var result = mockMvc.perform(get("/api/analytics/summary")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.open").value(2))
                .andExpect(jsonPath("$.resolvedStatus").value(2))
                .andExpect(jsonPath("$.openCritical").value(1))
                .andExpect(jsonPath("$.resolvedInWindow").value(2))
                .andExpect(jsonPath("$.slaOnTime").value(1))
                .andExpect(jsonPath("$.slaCompliancePercent").value(50.0))
                .andExpect(jsonPath("$.breachedCount").value(1))
                .andExpect(jsonPath("$.avgResolutionMinutes").value(810.0))
                .andReturn();
        assertThat(result).isNotNull();
    }

    @Test
    void distributionsAndTrendsGroupByDatabase() throws Exception {
        Instant day1 = Instant.parse("2026-01-10T08:00:00Z");
        Instant day2 = Instant.parse("2026-01-12T08:00:00Z");
        fixture(seed("fx-d1", IncidentStatus.OPEN, IncidentPriority.HIGH,
                hardwareCategoryId, adminId, null, day1, null, false));
        fixture(seed("fx-d2a", IncidentStatus.OPEN, IncidentPriority.HIGH,
                hardwareCategoryId, adminId, null, day2, null, false));
        fixture(seed("fx-d2b", IncidentStatus.CLOSED, IncidentPriority.LOW,
                networkCategoryId, adminId, engineerId, day2,
                day2.plus(Duration.ofMinutes(60)), false));

        mockMvc.perform(get("/api/analytics/summary")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.byStatus[?(@.key == 'OPEN')].count").value(2))
                .andExpect(jsonPath("$.byStatus[?(@.key == 'CLOSED')].count").value(1))
                .andExpect(jsonPath("$.byPriority[?(@.key == 'HIGH')].count").value(2))
                .andExpect(jsonPath("$.byCategory[0].name").value("Hardware"))
                .andExpect(jsonPath("$.byCategory[0].count").value(2));

        mockMvc.perform(get("/api/analytics/trends")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created[?(@.day == '2026-01-10')].count").value(1))
                .andExpect(jsonPath("$.created[?(@.day == '2026-01-12')].count").value(2))
                .andExpect(jsonPath("$.resolved[?(@.day == '2026-01-12')].count").value(1));
    }

    @Test
    void emptyRangeReturnsZerosAndEmptyArrays() throws Exception {
        mockMvc.perform(get("/api/analytics/summary")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", "1999-01-01").param("to", "1999-01-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.open").value(0))
                .andExpect(jsonPath("$.slaCompliancePercent").value(0.0))
                .andExpect(jsonPath("$.avgResolutionMinutes").value(0.0))
                .andExpect(jsonPath("$.breachedCount").value(0))
                .andExpect(jsonPath("$.byStatus").isEmpty())
                .andExpect(jsonPath("$.byPriority").isEmpty())
                .andExpect(jsonPath("$.byCategory").isEmpty());

        mockMvc.perform(get("/api/analytics/trends")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", "1999-01-01").param("to", "1999-01-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").isEmpty())
                .andExpect(jsonPath("$.resolved").isEmpty());
    }

    // ---------------------------------------------------------- role scoping

    @Test
    void employeeSummaryCountsOnlyOwnIncidents() throws Exception {
        Instant day = Instant.parse("2026-01-15T09:00:00Z");
        fixture(seed("fx-emp", IncidentStatus.OPEN, IncidentPriority.MEDIUM,
                hardwareCategoryId, employeeId, null, day, null, false));
        fixture(seed("fx-admin", IncidentStatus.OPEN, IncidentPriority.MEDIUM,
                hardwareCategoryId, adminId, null, day, null, false));

        mockMvc.perform(get("/api/analytics/summary")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.byStatus[?(@.key == 'OPEN')].count").value(1));
    }

    @Test
    void engineerSummaryCountsAssignedOrReported() throws Exception {
        Instant day = Instant.parse("2026-01-15T09:00:00Z");
        // reported by employee, assigned to engineer -> visible to engineer
        fixture(seed("fx-eng-mine", IncidentStatus.IN_PROGRESS, IncidentPriority.HIGH,
                hardwareCategoryId, employeeId, engineerId, day, null, false));
        // reported by admin, assigned to admin -> invisible to engineer
        fixture(seed("fx-eng-other", IncidentStatus.IN_PROGRESS, IncidentPriority.HIGH,
                hardwareCategoryId, adminId, adminId, day, null, false));
        // reported by engineer -> visible to engineer
        fixture(seed("fx-eng-rep", IncidentStatus.OPEN, IncidentPriority.LOW,
                networkCategoryId, engineerId, null, day, null, false));

        mockMvc.perform(get("/api/analytics/summary")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken))
                        .param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void dateRangeExcludesIncidentsOutsideWindow() throws Exception {
        Instant inside = Instant.parse("2026-01-15T09:00:00Z");
        Instant outside = Instant.parse("2025-06-10T09:00:00Z");
        fixture(seed("fx-in", IncidentStatus.OPEN, IncidentPriority.LOW,
                hardwareCategoryId, adminId, null, inside, null, false));
        fixture(seed("fx-out", IncidentStatus.OPEN, IncidentPriority.LOW,
                hardwareCategoryId, adminId, null, outside, null, false));

        mockMvc.perform(get("/api/analytics/summary")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    // ------------------------------------------------------- workload / auth

    @Test
    void workloadIsAdminOnlyAndCountsOpenAssignments() throws Exception {
        // The shared local database already contains demo/smoke assignments —
        // measure the engineer's baseline first and assert our fixture adds one.
        String baselineBody = mockMvc.perform(get("/api/analytics/workload")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int baseline = readEngineerOpenCount(baselineBody);

        Instant day = Instant.parse("2026-01-15T09:00:00Z");
        fixture(seed("fx-wl", IncidentStatus.IN_PROGRESS, IncidentPriority.MEDIUM,
                hardwareCategoryId, employeeId, engineerId, day, null, false));

        mockMvc.perform(get("/api/analytics/workload")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.userId == " + engineerId + ")].openCount")
                        .value(baseline + 1));

        mockMvc.perform(get("/api/analytics/workload")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/analytics/workload")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isForbidden());
    }

    private int readEngineerOpenCount(String workloadJson) {
        Object counts = com.jayway.jsonpath.JsonPath.read(workloadJson,
                "$[?(@.userId == " + engineerId + ")].openCount");
        if (!(counts instanceof java.util.List<?> rows) || rows.isEmpty()) {
            return 0;
        }
        return ((Number) rows.get(0)).intValue();
    }

    @Test
    void deadlinesAreScopedAndSplitOverdueFromUpcoming() throws Exception {
        // Overdue: deadline 2h in the past, still OPEN.
        long pastDeadline = seed("fx-overdue", IncidentStatus.OPEN, IncidentPriority.CRITICAL,
                hardwareCategoryId, employeeId, null,
                Instant.now().minus(Duration.ofHours(3)), null, false);
        fixture(pastDeadline);
        transactionTemplate.executeWithoutResult(s -> {
            Incident i = incidentRepository.findById(pastDeadline).orElseThrow();
            i.setSlaDeadline(Instant.now().minus(Duration.ofHours(2)));
            incidentRepository.save(i);
        });

        mockMvc.perform(get("/api/analytics/deadlines")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("horizonHours", "24"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdue[?(@.ticketNumber == 'fx-overdue')]").exists())
                .andExpect(jsonPath("$.overdue[0].minutesRemaining").isNumber());

        // The employee who reported it sees it; a random scope does not apply
        // here (employee scope == reporter), so verify employee sees it too.
        mockMvc.perform(get("/api/analytics/deadlines")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .param("horizonHours", "24"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overdue[?(@.ticketNumber == 'fx-overdue')]").exists());
    }

    // --------------------------------------------------------------- helpers

    /** Seeds a backdated incident (and an optional breach row); returns its id. */
    private long seed(
            String ticket, IncidentStatus status, IncidentPriority priority, long categoryId,
            long reporterId, Long assigneeId, Instant createdAt, Instant resolvedAt,
            boolean breached) {
        return transactionTemplate.execute(s -> {
            User reporter = userRepository.findById(reporterId).orElseThrow();
            User assignee = assigneeId == null ? null : userRepository.findById(assigneeId).orElseThrow();
            Category category = categoryRepository.findById(categoryId).orElseThrow();
            SlaPolicy policy = slaPolicyRepository.findByPriorityAndActiveTrue(priority).orElseThrow();
            Instant deadline = createdAt.plus(Duration.ofMinutes(policy.getResolutionMinutes()));
            Incident incident = new Incident(
                    ticket, "Analytics fixture " + ticket, "Hand-calc fixture",
                    status, priority, category, reporter, policy, deadline, deadline);
            incident.setAssignee(assignee);
            incident.setCreatedAt(createdAt);
            incident.setUpdatedAt(createdAt);
            if (resolvedAt != null) {
                incident.setResolvedAt(resolvedAt);
                if (status == IncidentStatus.CLOSED) {
                    incident.setClosedAt(resolvedAt.plus(Duration.ofHours(1)));
                }
            }
            Incident saved = incidentRepository.saveAndFlush(incident);
            if (breached) {
                slaBreachRepository.insertIfAbsent(
                        saved.getId(), 1, "RESOLVED_LATE",
                        resolvedAt != null ? resolvedAt : createdAt, deadline);
                // The row's created_at defaults to now; backdate it so the
                // windowed breach count sees it as detected in the fixture
                // period (detected_at was already backdated above).
                Instant breachCreated = resolvedAt != null ? resolvedAt : createdAt;
                jdbcTemplate.update(
                        "UPDATE sla_breaches SET created_at = ? WHERE incident_id = ?",
                        java.sql.Timestamp.from(breachCreated), saved.getId());
            }
            return saved.getId();
        });
    }

    private void fixture(long id) {
        fixtureIds.add(id);
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
