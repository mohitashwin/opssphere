package com.opssphere.incident;

import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.support.IncidentTestSupport;
import com.opssphere.support.IncidentTestSupport.IncidentView;
import com.opssphere.support.IncidentTestSupport.TicketLog;
import com.opssphere.user.RoleRepository;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Update rules (reporter/ADMIN, active statuses only, no mass assignment)
 * and the /assignee endpoint (ADMIN-only, T1/T2 semantics, eligibility).
 */
@SpringBootTest
@AutoConfigureMockMvc
class IncidentUpdateAssignTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String ENGINEER = "engineer1@opssphere.local";
    private static final String EMPLOYEE = "employee1@opssphere.local";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private IncidentRepository incidentRepository;

    private String adminToken;
    private String engineerToken;
    private String employeeToken;
    private long engineerId;
    private long adminId;
    private long employeeId;
    private long categoryId;
    private String otherEmployeeToken;
    private String otherEmployeeEmail;
    private final TicketLog created = new TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = token(ADMIN);
        engineerToken = token(ENGINEER);
        employeeToken = token(EMPLOYEE);
        engineerId = userRepository.findByEmail(ENGINEER).orElseThrow().getId();
        adminId = userRepository.findByEmail(ADMIN).orElseThrow().getId();
        employeeId = userRepository.findByEmail(EMPLOYEE).orElseThrow().getId();

        otherEmployeeEmail = "upd-emp-" + UUID.randomUUID() + "@test.local";
        User other = new User(otherEmployeeEmail, passwordEncoder.encode("Passw0rd!234"),
                "Otto", "Other", true);
        other.getRoles().add(roleRepository.findByName("EMPLOYEE").orElseThrow());
        userRepository.save(other);
        otherEmployeeToken = token(otherEmployeeEmail);

        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Email");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        userRepository.findByEmail(otherEmployeeEmail).ifPresent(userRepository::delete);
    }

    @Test
    void reporterCanEditTitleAndPriorityAndHistoryRecordsIt() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Original title", IncidentPriority.LOW, categoryId);
        created.add(view);

        mockMvc.perform(put("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Updated title\",\"priority\":\"HIGH\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Updated title"))
                .andExpect(jsonPath("$.priority").value("HIGH"))
                .andExpect(jsonPath("$.status").value("OPEN"));

        // SLA deadline is immutable on priority change (FR-S6)
        String json = mockMvc.perform(get("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat((Integer) com.jayway.jsonpath.JsonPath.read(json, "$.slaResolutionMinutes"))
                .isEqualTo(4320); // still the LOW policy snapshot from creation

        String history = mockMvc.perform(get("/api/incidents/" + view.ticket() + "/history")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> actions = com.jayway.jsonpath.JsonPath.read(history, "$[*].action");
        assertThat(actions).contains("UPDATE");
        List<String> details = com.jayway.jsonpath.JsonPath.read(history, "$[*].details");
        assertThat(details.get(details.size() - 1)).contains("title", "priority");
    }

    @Test
    void nonReporterEmployeeCannotEditAndUnknownIncidentIs404() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Not yours", IncidentPriority.LOW, categoryId);
        created.add(view);

        // out-of-scope resources are indistinguishable from missing ones
        mockMvc.perform(put("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(otherEmployeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Hijacked\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/incidents/INC-00000000-9999")
                        .header("Authorization", IncidentTestSupport.bearer(otherEmployeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Whatever\"}"))
                .andExpect(status().isNotFound());

        // an engineer who can SEE the incident still cannot edit it (not the reporter)
        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "ASSIGNED", engineerId, null, null);
        mockMvc.perform(put("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Engineer edit attempt\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanEditAnyIncidentButResolvedAndClosedAreFrozen() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Admin editable", IncidentPriority.MEDIUM, categoryId);
        created.add(view);
        String ticket = view.ticket();

        mockMvc.perform(put("/api/incidents/" + ticket)
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Admin clarified the description\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Admin clarified the description"));

        IncidentTestSupport.transition(mockMvc, adminToken, ticket,
                "ASSIGNED", engineerId, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, ticket,
                "IN_PROGRESS", null, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, ticket,
                "RESOLVED", null, "done", null);

        mockMvc.perform(put("/api/incidents/" + ticket)
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Nope\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INCIDENT_NOT_EDITABLE"));

        IncidentTestSupport.transition(mockMvc, adminToken, ticket, "CLOSED", null, null, null);
        mockMvc.perform(put("/api/incidents/" + ticket)
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Still nope\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INCIDENT_NOT_EDITABLE"));
    }

    @Test
    void protectedFieldsAreIgnoredOnUpdate() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Mass assignment probe", IncidentPriority.LOW, categoryId);
        created.add(view);

        mockMvc.perform(put("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Legit change\","
                                + "\"status\":\"CLOSED\","
                                + "\"assigneeId\":" + engineerId + ","
                                + "\"reporterId\":99999,"
                                + "\"ticketNumber\":\"INC-19990101-0001\","
                                + "\"slaDeadline\":\"2000-01-01T00:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Legit change"));

        String json = mockMvc.perform(get("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Object status = com.jayway.jsonpath.JsonPath.read(json, "$.status");
        Object assignee = com.jayway.jsonpath.JsonPath.read(json, "$.assigneeId");
        Object ticketNumber = com.jayway.jsonpath.JsonPath.read(json, "$.ticketNumber");
        assertThat(status).isEqualTo("OPEN");
        assertThat(assignee).isNull();
        assertThat(((Number) com.jayway.jsonpath.JsonPath.read(json, "$.reporterId")).longValue())
                .isEqualTo(employeeId);
        assertThat(ticketNumber).isEqualTo(view.ticket());
    }

    @Test
    void assignmentIsAdminOnlyWithEligibilityChecks() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Assignment rules", IncidentPriority.MEDIUM, categoryId);
        created.add(view);
        String ticket = view.ticket();
        String assignBody = "{\"assigneeId\":" + engineerId + "}";

        // engineers cannot assign
        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignBody))
                .andExpect(status().isForbidden());

        // employees cannot assign
        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignBody))
                .andExpect(status().isForbidden());

        // target must be ENGINEER/ADMIN
        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":" + employeeId + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ASSIGNEE"));

        // target must exist
        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":424242}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ASSIGNEE"));

        // admin assigns: OPEN -> ASSIGNED
        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(assignBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.assigneeId").value(engineerId));

        // in-place reassignment keeps status
        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":" + adminId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.assigneeId").value(adminId));

        // unassign (ASSIGNED -> OPEN)
        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.assigneeId").doesNotExist());

        // assigning an OPEN incident without a target is a 400
        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":null}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ASSIGNEE"));
    }

    @Test
    void assignmentIsRejectedOutsideOpenAndAssignedStates() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Late assignment", IncidentPriority.MEDIUM, categoryId);
        created.add(view);
        String ticket = view.ticket();
        IncidentTestSupport.transition(mockMvc, adminToken, ticket,
                "ASSIGNED", engineerId, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, ticket,
                "IN_PROGRESS", null, null, null);

        mockMvc.perform(put("/api/incidents/" + ticket + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":" + adminId + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
    }

    @Test
    void disabledUserCannotBeAssigned() throws Exception {
        String disabledEmail = "upd-eng-" + UUID.randomUUID() + "@test.local";
        User disabled = new User(disabledEmail, passwordEncoder.encode("Passw0rd!234"),
                "Dana", "Disabled", false);
        disabled.getRoles().add(roleRepository.findByName("ENGINEER").orElseThrow());
        userRepository.save(disabled);
        try {
            IncidentView view = IncidentTestSupport.create(
                    mockMvc, employeeToken, "Disabled target", IncidentPriority.LOW, categoryId);
            created.add(view);

            mockMvc.perform(put("/api/incidents/" + view.ticket() + "/assignee")
                            .header("Authorization", IncidentTestSupport.bearer(adminToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"assigneeId\":" + disabled.getId() + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_ASSIGNEE"));
        } finally {
            userRepository.findByEmail(disabledEmail).ifPresent(userRepository::delete);
        }
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
