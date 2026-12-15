package com.opssphere.auth;

import com.jayway.jsonpath.JsonPath;
import com.opssphere.incident.IncidentPriority;
import com.opssphere.security.JwtService;
import com.opssphere.support.AuthTestSupport;
import com.opssphere.support.IncidentTestSupport;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 7 auth hardening review coverage:
 * - role changes take effect on the next session (refresh), not on the
 *   already-issued access token (documented 15-minute staleness window);
 * - a user holding ADMIN+ENGINEER keeps full admin analytics scope.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RoleChangeEffectivenessTest {

    private static final String PASSWORD = "Passw0rd!234";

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
    private com.opssphere.incident.IncidentRepository incidentRepository;

    private String email;
    private long userId;
    private String adminToken;
    private long categoryId;
    private final IncidentTestSupport.TicketLog created = new IncidentTestSupport.TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        email = "rolechange-" + UUID.randomUUID() + "@test.local";
        User user = new User(email, passwordEncoder.encode(PASSWORD),
                "Rita", "Roles", true);
        user.getRoles().add(roleRepository.findByName("EMPLOYEE").orElseThrow());
        userId = userRepository.save(user).getId();
        adminToken = jwtService.createAccessToken(
                com.opssphere.security.UserPrincipal.from(
                        userRepository.findByEmail("admin@opssphere.local").orElseThrow()));
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Network");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        userRepository.findByEmail(email).ifPresent(userRepository::delete);
        userRepository.findByEmail("dual-" + email).ifPresent(userRepository::delete);
    }

    @Test
    void roleChangeAppliesAfterRefreshNotToTheIssuedAccessToken() throws Exception {
        AuthTestSupport.Session session = AuthTestSupport.login(mockMvc, email, PASSWORD);
        String employeeToken = session.accessToken();

        // The reporter creates their own incident so it is visible to them.
        String employeeBearer = IncidentTestSupport.bearer(employeeToken);
        IncidentTestSupport.IncidentView mine = IncidentTestSupport.create(
                mockMvc, employeeToken, "Role change visibility", IncidentPriority.LOW, categoryId);
        created.add(mine);

        // EMPLOYEE cannot add internal troubleshooting notes (403).
        mockMvc.perform(post("/api/incidents/" + mine.ticket() + "/comments")
                        .header("Authorization", employeeBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"note\",\"kind\":\"TROUBLESHOOTING\"}"))
                .andExpect(status().isForbidden());

        // Admin promotes the user to ENGINEER.
        mockMvc.perform(put("/api/admin/users/" + userId + "/roles")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"ENGINEER\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[0]").value("ENGINEER"));

        // The already-issued access token keeps the old authorities until it
        // expires (documented staleness window: access TTL 15 minutes).
        mockMvc.perform(post("/api/incidents/" + mine.ticket() + "/comments")
                        .header("Authorization", employeeBearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"note\",\"kind\":\"TROUBLESHOOTING\"}"))
                .andExpect(status().isForbidden());

        // Refresh issues a token carrying the new roles: the same call now
        // succeeds (ENGINEER may post troubleshooting notes on visible work).
        String refreshed = IncidentTestSupport.bearer(refresh(session));
        mockMvc.perform(post("/api/incidents/" + mine.ticket() + "/comments")
                        .header("Authorization", refreshed)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"note after refresh\",\"kind\":\"TROUBLESHOOTING\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void dualRoleUserKeepsFullAdminAnalyticsScope() throws Exception {
        String dualEmail = "dual-" + email;
        User dual = new User(dualEmail, passwordEncoder.encode(PASSWORD),
                "Dua", "Roles", true);
        dual.getRoles().add(roleRepository.findByName("ADMIN").orElseThrow());
        dual.getRoles().add(roleRepository.findByName("ENGINEER").orElseThrow());
        long dualId = userRepository.save(dual).getId();

        String dualToken = jwtService.createAccessToken(
                com.opssphere.security.UserPrincipal.from(
                        userRepository.findById(dualId).orElseThrow()));

        // Admin-only endpoint works (ADMIN half of the role set).
        mockMvc.perform(get("/api/analytics/workload")
                        .header("Authorization", "Bearer " + dualToken))
                .andExpect(status().isOk());

        // Summary must match the pure-admin scope (all incidents), not the
        // narrower engineer scope (assigned ∪ reported).
        Number adminTotal = JsonPath.read(
                mockMvc.perform(get("/api/analytics/summary")
                                .header("Authorization", "Bearer " + adminToken))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(),
                "$.total");
        Number dualTotal = JsonPath.read(
                mockMvc.perform(get("/api/analytics/summary")
                                .header("Authorization", "Bearer " + dualToken))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(),
                "$.total");
        assertThat(dualTotal.longValue()).isEqualTo(adminTotal.longValue());
    }

    private String refresh(AuthTestSupport.Session session) throws Exception {
        var result = mockMvc.perform(post("/api/auth/refresh")
                        .cookie(session.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }
}
