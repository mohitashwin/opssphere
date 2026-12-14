package com.opssphere.sla;

import com.opssphere.audit.AuditActions;
import com.opssphere.audit.AuditLog;
import com.opssphere.audit.AuditLogRepository;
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
import org.springframework.http.MediaType;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SLA policy read/update (FR-S1, FR-S6): authenticated read, admin-only
 * audited writes, validation bounds, and the guarantee that editing a policy
 * never rewrites deadlines of incidents that already exist.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SlaPolicyTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String ENGINEER = "engineer1@opssphere.local";
    private static final String EMPLOYEE = "employee1@opssphere.local";

    @Autowired
    private org.springframework.test.web.servlet.MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private AuditLogRepository auditLogRepository;
    @Autowired
    private IncidentRepository incidentRepository;

    private String adminToken;
    private String engineerToken;
    private String employeeToken;
    private long adminId;
    private long engineerId;
    private long categoryId;
    /** Original resolutionMinutes per priority, restored after every test. */
    private final Map<String, Integer> originals = new LinkedHashMap<>();
    private final TicketLog created = new TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = token(ADMIN);
        engineerToken = token(ENGINEER);
        employeeToken = token(EMPLOYEE);
        adminId = userRepository.findByEmail(ADMIN).orElseThrow().getId();
        engineerId = userRepository.findByEmail(ENGINEER).orElseThrow().getId();
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Software");
        originals.clear();
        for (Map<String, Object> policy : fetchPolicies()) {
            originals.put((String) policy.get("priority"), (Integer) policy.get("resolutionMinutes"));
        }
        assertThat(originals).hasSize(4);
    }

    @AfterEach
    void restorePolicies() throws Exception {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        created.all().clear();
        for (Map<String, Object> policy : fetchPolicies()) {
            String priority = (String) policy.get("priority");
            int current = (Integer) policy.get("resolutionMinutes");
            int original = originals.get(priority);
            if (current != original) {
                long id = ((Number) policy.get("id")).longValue();
                mockMvc.perform(put("/api/admin/sla-policies/" + id)
                                .header("Authorization", IncidentTestSupport.bearer(adminToken))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"resolutionMinutes\":" + original + "}"))
                        .andExpect(status().isOk());
            }
        }
    }

    @Test
    void policiesRequireAuthentication() throws Exception {
        mockMvc.perform(get("/api/sla-policies")).andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/sla-policies")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4));
        assertThat((Integer) policy("MEDIUM").get("resolutionMinutes"))
                .isEqualTo(originals.get("MEDIUM"));
    }

    @Test
    void adminUpdateIsAuditedAndVisibleOnRead() throws Exception {
        Map<String, Object> medium = policy("MEDIUM");
        long id = ((Number) medium.get("id")).longValue();
        int original = (Integer) medium.get("resolutionMinutes");
        int replacement = original == 600 ? 900 : 600;
        // Audit rows accumulate across runs (append-only, shared DB) — measure
        // the delta this PUT adds, not an absolute total.
        long auditsBefore = policyAudits(id);

        mockMvc.perform(put("/api/admin/sla-policies/" + id)
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionMinutes\":" + replacement + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolutionMinutes").value(replacement));

        assertThat(policyAudits(id) - auditsBefore).isEqualTo(1);

        Map<String, Object> reloaded = policy("MEDIUM");
        assertThat((Integer) reloaded.get("resolutionMinutes")).isEqualTo(replacement);
    }

    @Test
    void nonAdminsCannotUpdatePolicies() throws Exception {
        long id = ((Number) policy("MEDIUM").get("id")).longValue();
        String body = "{\"resolutionMinutes\":60}";

        mockMvc.perform(put("/api/admin/sla-policies/" + id)
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/admin/sla-policies/" + id)
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/admin/sla-policies/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void resolutionMinutesBoundsAreValidated() throws Exception {
        long id = ((Number) policy("MEDIUM").get("id")).longValue();

        mockMvc.perform(put("/api/admin/sla-policies/" + id)
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionMinutes\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(put("/api/admin/sla-policies/" + id)
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionMinutes\":43201}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void editingPolicyNeverRewritesExistingDeadlines() throws Exception {
        Map<String, Object> before = policy("MEDIUM");
        long policyId = ((Number) before.get("id")).longValue();
        int originalMinutes = (Integer) before.get("resolutionMinutes");
        int newMinutes = originalMinutes == 60 ? 120 : 60;

        // Incident created under the current policy.
        IncidentView existing = IncidentTestSupport.create(
                mockMvc, adminToken, "FR-S6 existing deadline", IncidentPriority.MEDIUM, categoryId);
        created.add(existing);
        String beforeJson = detailJson(existing.ticket());
        String originalDeadline = com.jayway.jsonpath.JsonPath.read(beforeJson, "$.slaDeadline");
        Instant originalCreatedAt = Instant.parse(
                com.jayway.jsonpath.JsonPath.read(beforeJson, "$.createdAt"));

        // Shrink the policy, then verify the existing incident is untouched.
        mockMvc.perform(put("/api/admin/sla-policies/" + policyId)
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionMinutes\":" + newMinutes + "}"))
                .andExpect(status().isOk());

        String afterJson = detailJson(existing.ticket());
        String deadlineAfterEdit = com.jayway.jsonpath.JsonPath.read(afterJson, "$.slaDeadline");
        assertThat(deadlineAfterEdit)
                .as("FR-S6: existing incidents keep their snapshotted deadline")
                .isEqualTo(originalDeadline);

        // A new incident picks up the new target: deadline - createdAt = newMinutes
        // (createdAt is stamped at persist, a few ms after the deadline base —
        // allow a small tolerance instead of exact truncation).
        IncidentView fresh = IncidentTestSupport.create(
                mockMvc, adminToken, "FR-S6 fresh deadline", IncidentPriority.MEDIUM, categoryId);
        created.add(fresh);
        String freshJson = detailJson(fresh.ticket());
        Instant freshCreatedAt = Instant.parse(
                com.jayway.jsonpath.JsonPath.read(freshJson, "$.createdAt"));
        Instant freshDeadline = Instant.parse(
                com.jayway.jsonpath.JsonPath.read(freshJson, "$.slaDeadline"));
        assertThat(Duration.between(freshCreatedAt, freshDeadline))
                .as("new incidents use the updated policy target")
                .isBetween(Duration.ofMinutes(newMinutes).minusSeconds(10),
                        Duration.ofMinutes(newMinutes).plusSeconds(10));
        // Sanity: the old incident's snapshot equals the original policy target.
        assertThat(Duration.between(originalCreatedAt, Instant.parse(originalDeadline)))
                .isBetween(Duration.ofMinutes(originalMinutes).minusSeconds(10),
                        Duration.ofMinutes(originalMinutes).plusSeconds(10));
    }

    // --------------------------------------------------------------- helpers

    private String detailJson(String ticket) throws Exception {
        return mockMvc.perform(get("/api/incidents/" + ticket)
                        .header("Authorization", IncidentTestSupport.bearer(adminToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** Absolute count of admin SLA_POLICY_UPDATED rows for one policy id. */
    private long policyAudits(long policyId) {
        return auditLogRepository.findAll().stream()
                .filter(a -> AuditActions.SLA_POLICY_UPDATED.equals(a.getAction()))
                .filter(a -> a.getActorId() != null && a.getActorId() == adminId)
                .filter(a -> a.getEntityId() != null && a.getEntityId() == policyId)
                .count();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> fetchPolicies() throws Exception {
        String json = mockMvc.perform(get("/api/sla-policies")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(json, "$");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> policy(String priority) throws Exception {
        return fetchPolicies().stream()
                .filter(p -> priority.equals(p.get("priority")))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No SLA policy for " + priority));
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
