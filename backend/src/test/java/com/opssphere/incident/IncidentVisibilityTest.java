package com.opssphere.incident;

import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.support.IncidentTestSupport;
import com.opssphere.support.IncidentTestSupport.IncidentView;
import com.opssphere.support.IncidentTestSupport.TicketLog;
import com.opssphere.user.RoleRepository;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import com.opssphere.auth.dto.LoginRequest;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Visibility scoping and IDOR defence (R2/R3): ADMIN sees all, ENGINEER sees
 * assigned ∪ own, EMPLOYEE sees own only — out-of-scope → 404. Also covers
 * internal (TROUBLESHOOTING) comment isolation (FR-I6).
 */
@SpringBootTest
@AutoConfigureMockMvc
class IncidentVisibilityTest {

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
    private String otherEmployeeToken;
    private String otherEmployeeEmail;
    private long engineerId;
    private long categoryId;
    private final TicketLog created = new TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = token(ADMIN);
        engineerToken = token(ENGINEER);
        employeeToken = token(EMPLOYEE);

        otherEmployeeEmail = "vis-emp-" + UUID.randomUUID() + "@test.local";
        User other = new User(otherEmployeeEmail, passwordEncoder.encode("Passw0rd!234"),
                "Vera", "Visitor", true);
        other.getRoles().add(roleRepository.findByName("EMPLOYEE").orElseThrow());
        userRepository.save(other);
        otherEmployeeToken = token(otherEmployeeEmail);

        engineerId = userRepository.findByEmail(ENGINEER).orElseThrow().getId();
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Network");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        userRepository.findByEmail(otherEmployeeEmail).ifPresent(userRepository::delete);
    }

    @Test
    void employeeCannotReadOthersIncidentAndListNeverLeaksIt() throws Exception {
        IncidentView mine = IncidentTestSupport.create(
                mockMvc, employeeToken, "Private report", IncidentPriority.LOW, categoryId);
        created.add(mine);

        mockMvc.perform(get("/api/incidents/" + mine.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(otherEmployeeToken)))
                .andExpect(status().isNotFound());

        String json = mockMvc.perform(get("/api/incidents")
                        .header("Authorization", IncidentTestSupport.bearer(otherEmployeeToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> tickets = com.jayway.jsonpath.JsonPath.read(json, "$.content[*].ticketNumber");
        assertThat(tickets).doesNotContain(mine.ticket());

        // the reporter still sees it
        IncidentTestSupport.fetch(mockMvc, employeeToken, mine.ticket());
    }

    @Test
    void engineerSeesOnlyAssignedOrOwnIncidents() throws Exception {
        IncidentView foreign = IncidentTestSupport.create(
                mockMvc, employeeToken, "Unassigned for engineer", IncidentPriority.MEDIUM, categoryId);
        created.add(foreign);

        mockMvc.perform(get("/api/incidents/" + foreign.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken)))
                .andExpect(status().isNotFound());

        // after assignment it becomes visible
        IncidentTestSupport.transition(mockMvc, adminToken, foreign.ticket(),
                "ASSIGNED", engineerId, null, null);
        IncidentTestSupport.fetch(mockMvc, engineerToken, foreign.ticket());

        // an incident the engineer reported is visible too
        IncidentView own = IncidentTestSupport.create(
                mockMvc, engineerToken, "Engineer own report", IncidentPriority.LOW, categoryId);
        created.add(own);
        IncidentTestSupport.fetch(mockMvc, engineerToken, own.ticket());

        String json = mockMvc.perform(get("/api/incidents")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> tickets = com.jayway.jsonpath.JsonPath.read(json, "$.content[*].ticketNumber");
        assertThat(tickets).contains(foreign.ticket(), own.ticket());

        // a third employee's unassigned incident must not appear
        IncidentView hidden = IncidentTestSupport.create(
                mockMvc, employeeToken, "Hidden from engineer", IncidentPriority.LOW, categoryId);
        created.add(hidden);
        String refreshed = mockMvc.perform(get("/api/incidents")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> refreshedTickets =
                com.jayway.jsonpath.JsonPath.read(refreshed, "$.content[*].ticketNumber");
        assertThat(refreshedTickets).doesNotContain(hidden.ticket());
    }

    @Test
    void adminSeesEveryIncident() throws Exception {
        IncidentView a = IncidentTestSupport.create(
                mockMvc, employeeToken, "Admin view A", IncidentPriority.LOW, categoryId);
        IncidentView b = IncidentTestSupport.create(
                mockMvc, otherEmployeeToken, "Admin view B", IncidentPriority.LOW, categoryId);
        created.add(a);
        created.add(b);

        IncidentTestSupport.fetch(mockMvc, adminToken, a.ticket());
        IncidentTestSupport.fetch(mockMvc, adminToken, b.ticket());
    }

    @Test
    void historyIsScopedLikeTheIncident() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "History scope", IncidentPriority.LOW, categoryId);
        created.add(view);

        mockMvc.perform(get("/api/incidents/" + view.ticket() + "/history")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mockMvc.perform(get("/api/incidents/" + view.ticket() + "/history")
                        .header("Authorization", IncidentTestSupport.bearer(otherEmployeeToken)))
                .andExpect(status().isNotFound());
    }

    @Test
    void troubleshootingNotesAreInvisibleToEmployees() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Comment visibility", IncidentPriority.MEDIUM, categoryId);
        created.add(view);
        String ticket = view.ticket();
        IncidentTestSupport.transition(mockMvc, adminToken, ticket,
                "ASSIGNED", engineerId, null, null);

        mockMvc.perform(post("/api/incidents/" + ticket + "/comments")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"I can see my own ticket\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/incidents/" + ticket + "/comments")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Internal: checked switch port 12\",\"kind\":\"TROUBLESHOOTING\"}"))
                .andExpect(status().isCreated());

        // engineer sees both kinds
        String engineerJson = mockMvc.perform(get("/api/incidents/" + ticket + "/comments")
                        .header("Authorization", IncidentTestSupport.bearer(engineerToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> engineerKinds = com.jayway.jsonpath.JsonPath.read(engineerJson, "$[*].kind");
        assertThat(engineerKinds).contains("NOTE", "TROUBLESHOOTING");

        // employee sees only NOTE
        String employeeJson = mockMvc.perform(get("/api/incidents/" + ticket + "/comments")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> employeeKinds = com.jayway.jsonpath.JsonPath.read(employeeJson, "$[*].kind");
        assertThat(employeeKinds).containsExactly("NOTE");

        // and cannot post internal notes
        mockMvc.perform(post("/api/incidents/" + ticket + "/comments")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"pretend internal\",\"kind\":\"TROUBLESHOOTING\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void anonymousCallerCannotReadIncidents() throws Exception {
        mockMvc.perform(get("/api/incidents"))
                .andExpect(status().isUnauthorized());
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
