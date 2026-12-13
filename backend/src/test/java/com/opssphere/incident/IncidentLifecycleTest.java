package com.opssphere.incident;

import com.opssphere.incident.dto.IncidentDetail;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T1–T7 lifecycle, SLA snapshot/shift (FR-S6/FR-S7), actor rules and the
 * append-only history, all through the real HTTP contract.
 */
@SpringBootTest
@AutoConfigureMockMvc
class IncidentLifecycleTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String ENGINEER = "engineer1@opssphere.local";
    private static final String EMPLOYEE = "employee1@opssphere.local";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @Autowired
    private com.opssphere.user.RoleRepository roleRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private IncidentRepository incidentRepository;

    private String adminToken;
    private String engineerToken;
    private String employeeToken;
    private long engineerId;
    private long mediumCategoryId;
    private String tempEngineerEmail;
    private final TicketLog created = new TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = token(ADMIN);
        engineerToken = token(ENGINEER);
        employeeToken = token(EMPLOYEE);
        engineerId = userRepository.findByEmail(ENGINEER).orElseThrow().getId();
        mediumCategoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Software");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        if (tempEngineerEmail != null) {
            userRepository.findByEmail(tempEngineerEmail).ifPresent(userRepository::delete);
            tempEngineerEmail = null;
        }
    }

    @Test
    void createReturnsTicketSlaSnapshotAndCreateHistory() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Laptop will not boot", IncidentPriority.MEDIUM, mediumCategoryId);
        created.add(view);

        assertThat(view.ticket()).matches("INC-\\d{8}-\\d{4}");
        assertThat(view.status()).isEqualTo("OPEN");
        assertThat(view.version()).isZero();

        String json = mockMvc.perform(get("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.slaResolutionMinutes").value(1440))
                .andExpect(jsonPath("$.originalSlaDeadline").isNotEmpty())
                .andExpect(jsonPath("$.resolvedAt").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        Instant createdAt = Instant.parse(read(json, "$.createdAt"));
        Instant slaDeadline = Instant.parse(read(json, "$.slaDeadline"));
        Instant original = Instant.parse(read(json, "$.originalSlaDeadline"));
        // FR-S2: deadline = creation + priority target (MEDIUM = 24h), same at birth
        assertThat(Duration.between(createdAt, slaDeadline).toMinutes()).isBetween(1438L, 1442L);
        assertThat(original).isEqualTo(slaDeadline);

        mockMvc.perform(get("/api/incidents/" + view.ticket() + "/history")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].action").value("CREATE"))
                .andExpect(jsonPath("$[0].fromStatus").doesNotExist())
                .andExpect(jsonPath("$[0].toStatus").value("OPEN"));
    }

    @Test
    void fullLifecycleWalksT1ThroughT7WithSlaShiftOnReopen() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "VPN unreachable", IncidentPriority.HIGH, mediumCategoryId);
        created.add(view);
        String ticket = view.ticket();
        Instant originalSla = Instant.parse(read(detailJson(employeeToken, ticket), "$.originalSlaDeadline"));
        Instant slaBeforeReopen = Instant.parse(read(detailJson(employeeToken, ticket), "$.slaDeadline"));

        // T1: admin assigns an enabled engineer
        IncidentView assigned = IncidentTestSupport.transition(
                mockMvc, adminToken, ticket, "ASSIGNED", engineerId, null, null);

        // T3: the assigned engineer starts work
        IncidentView inProgress = IncidentTestSupport.transition(
                mockMvc, engineerToken, ticket, "IN_PROGRESS", null, null, null);
        assertThat(inProgress.version()).isGreaterThan(assigned.version());

        // T4: engineer resolves with a resolution note
        IncidentView resolved = IncidentTestSupport.transition(
                mockMvc, engineerToken, ticket, "RESOLVED", null, "Replaced VPN profile", null);
        String resolvedJson = detailJson(employeeToken, ticket);
        assertThat(read(resolvedJson, "$.resolvedAt")).isNotNull();

        // T5: reporter reopens inside the 72h window — resolved time must not
        // consume the SLA (shift is only a few seconds here, but must be > 0)
        IncidentView reopened = IncidentTestSupport.transition(
                mockMvc, employeeToken, ticket, "IN_PROGRESS", null, null, null);
        assertThat(reopened.status()).isEqualTo("IN_PROGRESS");
        String reopenedJson = detailJson(employeeToken, ticket);
        assertThat(read(reopenedJson, "$.resolvedAt")).isNull();
        Instant slaAfterReopen = Instant.parse(read(reopenedJson, "$.slaDeadline"));
        assertThat(slaAfterReopen).isAfter(slaBeforeReopen);
        assertThat(Instant.parse(read(reopenedJson, "$.originalSlaDeadline"))).isEqualTo(originalSla);

        // T4 again, then T6 closes and T7 reopens from closed
        IncidentTestSupport.transition(mockMvc, engineerToken, ticket, "RESOLVED", null,
                "Second resolution", null);
        IncidentView closed = IncidentTestSupport.transition(
                mockMvc, adminToken, ticket, "CLOSED", null, null, null);
        assertThat(closed.status()).isEqualTo("CLOSED");

        IncidentView reopenedFromClosed = IncidentTestSupport.transition(
                mockMvc, adminToken, ticket, "OPEN", null, null, null);
        String finalJson = detailJson(adminToken, ticket);
        assertThat(read(finalJson, "$.closedAt")).isNull();
        assertThat(read(finalJson, "$.resolvedAt")).isNull();
        assertThat(read(finalJson, "$.assigneeId")).isNull();
        Instant slaAfterCloseReopen = Instant.parse(read(finalJson, "$.slaDeadline"));
        assertThat(slaAfterCloseReopen).isAfter(slaAfterReopen);
        assertThat(Instant.parse(read(finalJson, "$.originalSlaDeadline"))).isEqualTo(originalSla);

        List<String> actions = actions(adminToken, ticket);
        assertThat(actions).containsExactly(
                "CREATE",
                "STATUS", "STATUS", "STATUS", "STATUS", "STATUS", "STATUS", "STATUS");
    }

    @Test
    void illegalTransitionReturns409InvalidTransition() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Illegal jump", IncidentPriority.LOW, mediumCategoryId);
        created.add(view);

        mockMvc.perform(post("/api/incidents/" + view.ticket() + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"CLOSED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));

        mockMvc.perform(post("/api/incidents/" + view.ticket() + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"IN_PROGRESS\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
    }

    @Test
    void wrongActorRulesReturn403() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Actor rules", IncidentPriority.MEDIUM, mediumCategoryId);
        created.add(view);
        String ticket = view.ticket();

        // T1 is admin-only — the reporter can see the incident, so 403 (not 404)
        mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"ASSIGNED\",\"assigneeId\":" + engineerId + "}"))
                .andExpect(status().isForbidden());

        // an engineer who cannot see the incident gets 404 (out-of-scope rule)
        mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"ASSIGNED\",\"assigneeId\":" + engineerId + "}"))
                .andExpect(status().isNotFound());

        // second engineer REPORTS their own incident assigned to engineer1, so
        // they can see it — then T3/T4 as a non-assignee must be 403
        tempEngineerEmail = "life-eng2-" + java.util.UUID.randomUUID() + "@test.local";
        com.opssphere.user.User otherEngineer = new com.opssphere.user.User(
                tempEngineerEmail,
                passwordEncoder.encode("Passw0rd!234"),
                "Erik", "Second", true);
        otherEngineer.getRoles().add(roleRepository.findByName("ENGINEER").orElseThrow());
        userRepository.save(otherEngineer);
        String otherEngineerToken = jwtService.createAccessToken(
                UserPrincipal.from(otherEngineer));
        {
            IncidentView own = IncidentTestSupport.create(
                    mockMvc, otherEngineerToken, "Reported by second engineer",
                    IncidentPriority.MEDIUM, mediumCategoryId);
            created.add(own);
            IncidentTestSupport.transition(mockMvc, adminToken, own.ticket(),
                    "ASSIGNED", engineerId, null, null);

            mockMvc.perform(post("/api/incidents/" + own.ticket() + "/transition")
                            .header("Authorization", IncidentTestSupport.bearer(otherEngineerToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"to\":\"IN_PROGRESS\"}"))
                    .andExpect(status().isForbidden());

            IncidentTestSupport.transition(mockMvc, engineerToken, own.ticket(),
                    "IN_PROGRESS", null, null, null);
            mockMvc.perform(post("/api/incidents/" + own.ticket() + "/transition")
                            .header("Authorization", IncidentTestSupport.bearer(otherEngineerToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"to\":\"RESOLVED\",\"resolutionNote\":\"not mine\"}"))
                    .andExpect(status().isForbidden());

            // T3 by the reporter of the first incident (visible, not assignee) → 403
            IncidentTestSupport.transition(mockMvc, adminToken, ticket,
                    "ASSIGNED", engineerId, null, null);
            mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                            .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"to\":\"IN_PROGRESS\"}"))
                    .andExpect(status().isForbidden());

            // T6/T7 are admin-only even for the reporter
            IncidentTestSupport.transition(mockMvc, engineerToken, ticket,
                    "IN_PROGRESS", null, null, null);
            IncidentTestSupport.transition(mockMvc, engineerToken, ticket,
                    "RESOLVED", null, "done", null);
            mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                            .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"to\":\"CLOSED\"}"))
                    .andExpect(status().isForbidden());

            IncidentTestSupport.transition(mockMvc, adminToken, ticket,
                    "CLOSED", null, null, null);
            mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                            .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"to\":\"OPEN\"}"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void resolutionNoteIsRequiredForT4() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Needs a note", IncidentPriority.MEDIUM, mediumCategoryId);
        created.add(view);
        String ticket = view.ticket();
        IncidentTestSupport.transition(mockMvc, adminToken, ticket, "ASSIGNED", engineerId, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, ticket, "IN_PROGRESS", null, null, null);

        mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"RESOLVED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'resolutionNote')]").exists());

        // whitespace-only note is rejected the same way
        mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"RESOLVED\",\"resolutionNote\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'resolutionNote')]").exists());
    }

    @Test
    void reporterReopenExpiresAfterWindowButAdminCanStillReopen() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Stale reopen", IncidentPriority.LOW, mediumCategoryId);
        created.add(view);
        String ticket = view.ticket();
        IncidentTestSupport.transition(mockMvc, adminToken, ticket, "ASSIGNED", engineerId, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, ticket, "IN_PROGRESS", null, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, ticket, "RESOLVED", null, "fixed", null);

        // age the resolution 73 hours into the past (window is 72h)
        Incident aged = incidentRepository.findByTicketNumber(ticket).orElseThrow();
        Instant resolvedAt = Instant.now().minus(Duration.ofHours(73));
        aged.setResolvedAt(resolvedAt);
        Instant slaBefore = aged.getSlaDeadline();
        incidentRepository.save(aged);

        mockMvc.perform(post("/api/incidents/" + ticket + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"IN_PROGRESS\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REOPEN_WINDOW_EXPIRED"));

        // admin bypasses the window; SLA shifts by the full 73h
        IncidentView reopened = IncidentTestSupport.transition(
                mockMvc, adminToken, ticket, "IN_PROGRESS", null, null, null);
        assertThat(reopened.status()).isEqualTo("IN_PROGRESS");

        String json = detailJson(adminToken, ticket);
        assertThat(read(json, "$.resolvedAt")).isNull();
        Instant slaAfter = Instant.parse(read(json, "$.slaDeadline"));
        long shiftedMinutes = Duration.between(slaBefore, slaAfter).toMinutes();
        assertThat(shiftedMinutes).isBetween(4375L, 4385L); // 73h ± 5min
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }

    private String detailJson(String token, String ticket) throws Exception {
        return mockMvc.perform(get("/api/incidents/" + ticket)
                        .header("Authorization", IncidentTestSupport.bearer(token)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private List<String> actions(String token, String ticket) throws Exception {
        String json = mockMvc.perform(get("/api/incidents/" + ticket + "/history")
                        .header("Authorization", IncidentTestSupport.bearer(token)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(json, "$[*].action");
    }

    private static String read(String json, String path) {
        Object value = com.jayway.jsonpath.JsonPath.read(json, path);
        return value == null ? null : String.valueOf(value);
    }
}
