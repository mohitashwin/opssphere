package com.opssphere.audit;

import com.opssphere.incident.IncidentPriority;
import com.opssphere.incident.IncidentRepository;
import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.support.AuthTestSupport;
import com.opssphere.support.AuthTestSupport.Session;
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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Audit log persistence and access rules (FR-L1..L4): auth events, incident
 * lifecycle, user management, admin-only append-only access, action filters
 * and the guarantee that passwords never reach the log.
 *
 * Counting helpers scope by entity id (and unique markers) because test
 * incidents share generated ticket numbers and audit rows accumulate across
 * the whole suite.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuditTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String ENGINEER = "engineer1@opssphere.local";
    private static final String PASSWORD = "DevPass!2026";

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
    private long adminId;
    private long engineerId;
    private long categoryId;
    private Long disposableUserId;
    private final TicketLog created = new TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = token(ADMIN);
        engineerToken = token(ENGINEER);
        adminId = userRepository.findByEmail(ADMIN).orElseThrow().getId();
        engineerId = userRepository.findByEmail(ENGINEER).orElseThrow().getId();
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Software");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        created.all().clear();
        if (disposableUserId != null) {
            userRepository.deleteById(disposableUserId);
            disposableUserId = null;
        }
    }

    // ------------------------------------------------------------ auth events

    @Test
    void loginSuccessFailureAndLogoutAreAudited() throws Exception {
        long before = count(AuditActions.LOGIN_SUCCESS, adminId, null, "admin@opssphere.local");
        AuthTestSupport.login(mockMvc, ADMIN, PASSWORD);
        assertThat(count(AuditActions.LOGIN_SUCCESS, adminId, null, "admin@opssphere.local"))
                .isEqualTo(before + 1);

        // Unique email => unique rate-limit key and a stable details marker.
        String missing = "audit-missing-" + UUID.randomUUID() + "@opssphere.local";
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + missing + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized());
        // recordIndependent: the login transaction rolled back with the
        // BadCredentialsException, yet the failure row committed.
        assertThat(count(AuditActions.LOGIN_FAILURE, null, null, missing)).isEqualTo(1);

        Session session = AuthTestSupport.login(mockMvc, ADMIN, PASSWORD);
        long beforeLogout = count(AuditActions.LOGOUT, adminId, null, null);
        mockMvc.perform(post("/api/auth/logout")
                        .cookie(session.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isNoContent());
        assertThat(count(AuditActions.LOGOUT, adminId, null, null)).isEqualTo(beforeLogout + 1);
    }

    // ------------------------------------------------------- incident events

    @Test
    void incidentLifecycleActionsAreAudited() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Audit probe incident", IncidentPriority.MEDIUM, categoryId);
        created.add(view);
        long id = view.id();

        assertThat(count(AuditActions.INCIDENT_CREATED, adminId, id, null)).isEqualTo(1);

        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "ASSIGNED", engineerId, null, view.version());
        assertThat(count(AuditActions.INCIDENT_STATUS_CHANGED, adminId, id, null)).isEqualTo(1);

        mockMvc.perform(put("/api/incidents/" + view.ticket() + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":" + engineerId + "}"))
                .andExpect(status().isOk());
        assertThat(count(AuditActions.INCIDENT_ASSIGNED, adminId, id, null)).isEqualTo(1);

        mockMvc.perform(post("/api/incidents/" + view.ticket() + "/comments")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"audit probe comment\"}"))
                .andExpect(status().isCreated());
        assertThat(count(AuditActions.COMMENT_ADDED, adminId, id, null)).isEqualTo(1);
    }

    // --------------------------------------------------------- user events

    @Test
    void userManagementActionsAreAudited() throws Exception {
        String email = "audit-user-" + UUID.randomUUID() + "@opssphere.local";
        String body = mockMvc.perform(post("/api/admin/users")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                                + "\",\"firstName\":\"Audit\",\"lastName\":\"Probe\","
                                + "\"roles\":[\"EMPLOYEE\"]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        disposableUserId = ((Number) com.jayway.jsonpath.JsonPath.read(body, "$.id")).longValue();

        assertThat(count(AuditActions.USER_CREATED, adminId, disposableUserId, null)).isEqualTo(1);

        mockMvc.perform(patch("/api/admin/users/" + disposableUserId + "/enabled")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk());
        assertThat(count(AuditActions.USER_DISABLED, adminId, disposableUserId, null)).isEqualTo(1);
    }

    // ------------------------------------------------------ access + filters

    @Test
    void auditLogIsAdminOnlyAndAppendOnly() throws Exception {
        mockMvc.perform(get("/api/admin/audit-logs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/audit-logs")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/audit-logs")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());
        // Append-only: no write mappings exist on the controller.
        mockMvc.perform(post("/api/admin/audit-logs")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void filtersNarrowTheReturnedEntries() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, adminToken, "Audit filter probe", IncidentPriority.LOW, categoryId);
        created.add(view);

        String byAction = mockMvc.perform(get("/api/admin/audit-logs")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("action", "auth_login_success")
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> actions = com.jayway.jsonpath.JsonPath.read(byAction, "$.content[*].action");
        assertThat(actions).isNotEmpty().allSatisfy(a -> assertThat(a).isEqualTo("AUTH_LOGIN_SUCCESS"));

        String byEntity = mockMvc.perform(get("/api/admin/audit-logs")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("entityType", "INCIDENT")
                        .param("entityId", String.valueOf(view.id()))
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Number> ids = com.jayway.jsonpath.JsonPath.read(byEntity, "$.content[*].entityId");
        assertThat(ids).isNotEmpty().allSatisfy(id -> assertThat(id.longValue()).isEqualTo(view.id()));

        String bySearch = mockMvc.perform(get("/api/admin/audit-logs")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .param("search", "Audit filter probe")
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> details = com.jayway.jsonpath.JsonPath.read(bySearch, "$.content[*].details");
        assertThat(details).isNotEmpty()
                .allSatisfy(d -> assertThat(d).contains("Audit filter probe"));
    }

    // --------------------------------------------------------- sensitive data

    @Test
    void passwordsNeverReachTheAuditLog() throws Exception {
        String probePassword = "S3cret-Audit-Probe-" + UUID.randomUUID();

        String missing = "audit-secret-" + UUID.randomUUID() + "@opssphere.local";
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + missing + "\",\"password\":\"" + probePassword + "\"}"))
                .andExpect(status().isUnauthorized());

        String email = "audit-secret-user-" + UUID.randomUUID() + "@opssphere.local";
        String body = mockMvc.perform(post("/api/admin/users")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + probePassword
                                + "\",\"firstName\":\"Secret\",\"lastName\":\"Probe\","
                                + "\"roles\":[\"EMPLOYEE\"]}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        disposableUserId = ((Number) com.jayway.jsonpath.JsonPath.read(body, "$.id")).longValue();

        boolean leaked = auditLogRepository.findAll().stream()
                .map(AuditLog::getDetails)
                .filter(d -> d != null)
                .anyMatch(d -> d.contains(probePassword));
        assertThat(leaked)
                .as("the password used for the failed login and the user creation must not appear in audit details")
                .isFalse();
    }

    // --------------------------------------------------------------- helpers

    private long count(String action, Long actorId, Long entityId, String detailsContains) {
        return auditLogRepository.findAll().stream()
                .filter(a -> action.equals(a.getAction()))
                .filter(a -> actorId == null || actorId.equals(a.getActorId()))
                .filter(a -> entityId == null || entityId.equals(a.getEntityId()))
                .filter(a -> detailsContains == null
                        || (a.getDetails() != null && a.getDetails().contains(detailsContains)))
                .count();
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
