package com.opssphere.incident;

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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Optimistic locking (@Version → 409 CONFLICT on stale expectedVersion) and
 * ticket-number uniqueness (DB constraint is the source of truth).
 */
@SpringBootTest
@AutoConfigureMockMvc
class IncidentConcurrencyTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String EMPLOYEE = "employee1@opssphere.local";

    @Autowired
    private MockMvc mockMvc;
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

    private String adminToken;
    private String employeeToken;
    private long categoryId;
    private final TicketLog created = new TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = token(ADMIN);
        employeeToken = token(EMPLOYEE);
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Other");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }

    @Test
    void staleExpectedVersionOnUpdateReturns409Conflict() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Version conflict update", IncidentPriority.LOW, categoryId);
        created.add(view);

        // first edit wins and bumps the version
        mockMvc.perform(put("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"First write\",\"expectedVersion\":" + view.version() + "}"))
                .andExpect(status().isOk());

        // second edit with the original version must lose
        mockMvc.perform(put("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Second write\",\"expectedVersion\":" + view.version() + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        String json = mockMvc.perform(get("/api/incidents/" + view.ticket())
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Object title = com.jayway.jsonpath.JsonPath.read(json, "$.title");
        assertThat(title).isEqualTo("First write");
    }

    @Test
    void staleExpectedVersionOnTransitionReturns409Conflict() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Version conflict transition", IncidentPriority.LOW, categoryId);
        created.add(view);

        // bump the version via assignment…
        IncidentTestSupport.transition(mockMvc, adminToken, view.ticket(),
                "ASSIGNED", userRepository.findByEmail("engineer1@opssphere.local")
                        .orElseThrow().getId(), null, null);

        // …then attempt T2 with the original (stale) version
        mockMvc.perform(post("/api/incidents/" + view.ticket() + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"OPEN\",\"expectedVersion\":" + view.version() + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void staleExpectedVersionOnAssignReturns409Conflict() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Version conflict assign", IncidentPriority.LOW, categoryId);
        created.add(view);
        long engineerId = userRepository.findByEmail("engineer1@opssphere.local")
                .orElseThrow().getId();

        mockMvc.perform(put("/api/incidents/" + view.ticket() + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":" + engineerId
                                + ",\"expectedVersion\":" + view.version() + "}"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/incidents/" + view.ticket() + "/assignee")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":" + engineerId
                                + ",\"expectedVersion\":" + view.version() + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));
    }

    @Test
    void sequentialCreatesProduceUniqueFormattedTickets() throws Exception {
        Set<String> tickets = new HashSet<>();
        for (int i = 0; i < 5; i++) {
            IncidentView view = IncidentTestSupport.create(
                    mockMvc, employeeToken, "Uniqueness probe " + i,
                    IncidentPriority.LOW, categoryId);
            created.add(view);
            assertThat(view.ticket()).matches("INC-\\d{8}-\\d{4}");
            assertThat(tickets.add(view.ticket())).isTrue();
        }
        assertThat(tickets).hasSize(5);
    }

    @Test
    void databaseRejectsDuplicateTicketNumbers() throws Exception {
        IncidentView view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Duplicate ticket probe",
                IncidentPriority.LOW, categoryId);
        created.add(view);

        // EntityGraph on findByTicketNumber loads reporter/category/policy eagerly
        Incident reference = incidentRepository.findByTicketNumber(view.ticket()).orElseThrow();
        User reporter = reference.getReporter();
        Category category = reference.getCategory();
        SlaPolicy policy = reference.getSlaPolicy();
        Instant now = Instant.now();

        assertThatThrownBy(() -> incidentRepository.saveAndFlush(new Incident(
                reference.getTicketNumber(),
                "Duplicate ticket probe",
                "Must violate the unique constraint",
                IncidentStatus.OPEN,
                IncidentPriority.LOW,
                category,
                reporter,
                policy,
                now,
                now)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
