package com.opssphere.incident;

import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.support.IncidentTestSupport;
import com.opssphere.support.IncidentTestSupport.IncidentView;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * List contract (ADR-005): filters, whitelisted sorting with priority rank,
 * pagination envelope and clamping — executed server-side in one query.
 * All assertions are scoped by a run-unique title marker so leftover rows
 * from other (even crashed) test runs can never pollute the results.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IncidentQueryTest {

    private static final String ADMIN = "admin@opssphere.local";
    private static final String ENGINEER = "engineer1@opssphere.local";
    private static final String EMPLOYEE = "employee1@opssphere.local";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private IncidentRepository incidentRepository;

    private String adminToken;
    private String engineerToken;
    private String employeeToken;
    private long engineerId;
    private long categoryId;
    private String marker;

    private String openCritical;
    private String inProgressLow;
    private String resolvedMedium;
    private String closedHigh;

    @BeforeAll
    void setUpFixture() throws Exception {
        adminToken = token(ADMIN);
        engineerToken = token(ENGINEER);
        employeeToken = token(EMPLOYEE);
        engineerId = userRepository.findByEmail(ENGINEER).orElseThrow().getId();
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Hardware");
        marker = "QF" + System.nanoTime();

        IncidentView critical = IncidentTestSupport.create(
                mockMvc, employeeToken, marker + "-critical", IncidentPriority.CRITICAL, categoryId);
        openCritical = critical.ticket();

        IncidentView low = IncidentTestSupport.create(
                mockMvc, employeeToken, marker + "-low", IncidentPriority.LOW, categoryId);
        inProgressLow = low.ticket();
        IncidentTestSupport.transition(mockMvc, adminToken, inProgressLow,
                "ASSIGNED", engineerId, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, inProgressLow,
                "IN_PROGRESS", null, null, null);

        IncidentView medium = IncidentTestSupport.create(
                mockMvc, employeeToken, marker + "-medium", IncidentPriority.MEDIUM, categoryId);
        resolvedMedium = medium.ticket();
        IncidentTestSupport.transition(mockMvc, adminToken, resolvedMedium,
                "ASSIGNED", engineerId, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, resolvedMedium,
                "IN_PROGRESS", null, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, resolvedMedium,
                "RESOLVED", null, "fixture resolved", null);

        IncidentView high = IncidentTestSupport.create(
                mockMvc, employeeToken, marker + "-high", IncidentPriority.HIGH, categoryId);
        closedHigh = high.ticket();
        IncidentTestSupport.transition(mockMvc, adminToken, closedHigh,
                "ASSIGNED", engineerId, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, closedHigh,
                "IN_PROGRESS", null, null, null);
        IncidentTestSupport.transition(mockMvc, engineerToken, closedHigh,
                "RESOLVED", null, "fixture resolved", null);
        IncidentTestSupport.transition(mockMvc, adminToken, closedHigh,
                "CLOSED", null, null, null);
    }

    @org.junit.jupiter.api.AfterAll
    void tearDownFixture() {
        for (String ticket : new String[] {
                openCritical, inProgressLow, resolvedMedium, closedHigh}) {
            if (ticket != null) {
                incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
            }
        }
    }

    @Test
    void filtersByStatusPrioritySearchAndAssignee() throws Exception {
        String scope = "?search=" + marker;
        assertThat(tickets(scope + "&status=OPEN")).containsExactly(openCritical);
        assertThat(tickets(scope + "&status=RESOLVED")).containsExactly(resolvedMedium);
        assertThat(tickets(scope + "&priority=CRITICAL")).containsExactly(openCritical);
        assertThat(tickets(scope + "&priority=LOW")).containsExactly(inProgressLow);
        assertThat(tickets("?search=" + openCritical)).containsExactly(openCritical);
        assertThat(tickets(scope + "&assigneeId=" + engineerId))
                .containsExactlyInAnyOrder(inProgressLow, resolvedMedium, closedHigh);
        assertThat(tickets(scope + "&status=OPEN&priority=CRITICAL")).containsExactly(openCritical);
        assertThat(tickets(scope + "&status=OPEN&priority=LOW")).isEmpty();
        assertThat(tickets(scope + "&categoryId=" + categoryId)).hasSize(4);
    }

    @Test
    void paginationFollowsTheAdr005Envelope() throws Exception {
        String scope = "?search=" + marker;
        String page0 = list(scope + "&page=0&size=2");
        assertThat(read(page0, "$.page")).isEqualTo(0);
        assertThat(read(page0, "$.size")).isEqualTo(2);
        assertThat(read(page0, "$.totalElements")).isEqualTo(4);
        assertThat(read(page0, "$.totalPages")).isEqualTo(2);
        assertThat(content(page0)).hasSize(2);

        String page1 = list(scope + "&page=1&size=2");
        assertThat(content(page1)).hasSize(2);
        // pages do not overlap
        assertThat(content(page0)).doesNotContainAnyElementsOf(content(page1));

        String beyond = list(scope + "&page=9&size=2");
        assertThat(content(beyond)).isEmpty();
        assertThat(read(beyond, "$.totalElements")).isEqualTo(4);
    }

    @Test
    void sizeIsClampedTo100AndPageIsNonNegative() throws Exception {
        String clamped = list("?search=" + marker + "&page=0&size=1000");
        assertThat((Integer) read(clamped, "$.size")).isEqualTo(100);

        String negativePage = list("?search=" + marker + "&page=-5&size=2");
        assertThat((Integer) read(negativePage, "$.page")).isZero();
    }

    @Test
    void unknownSortFieldIsRejected() throws Exception {
        mockMvc.perform(get("/api/incidents?sort=secretColumn")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SORT"));
    }

    @Test
    void prioritySortUsesSeverityRankNotAlphabeticalOrder() throws Exception {
        // alphabetical asc would place LOW before MEDIUM; rank puts MEDIUM first
        String json = list("?search=" + marker + "&sort=PRIORITY&asc=true");
        List<String> tickets = content(json);
        assertThat(tickets.indexOf(resolvedMedium))
                .isLessThan(tickets.indexOf(inProgressLow));

        // descending puts LOW first (rank 4) and CRITICAL last (rank 1)
        String desc = list("?search=" + marker + "&sort=PRIORITY&asc=false");
        List<String> descTickets = content(desc);
        assertThat(descTickets.get(0)).isEqualTo(inProgressLow);
        assertThat(descTickets.get(descTickets.size() - 1)).isEqualTo(openCritical);
    }

    @Test
    void defaultSortIsNewestFirst() throws Exception {
        List<String> tickets = content(list("?search=" + marker + "&size=10"));
        assertThat(tickets.get(0)).isEqualTo(closedHigh); // created last
        assertThat(tickets.get(tickets.size() - 1)).isEqualTo(openCritical);
    }

    @Test
    void slaDeadlineAndTicketSortsAreWhitelisted() throws Exception {
        assertThat(content(list("?search=" + marker + "&sort=SLA_DEADLINE&asc=true"))).hasSize(4);
        assertThat(content(list("?search=" + marker + "&sort=TICKET&asc=true"))).hasSize(4);
        assertThat(content(list("?search=" + marker + "&sort=UPDATED&asc=false"))).hasSize(4);
    }

    @Test
    void employeeListOnlyContainsOwnIncidents() throws Exception {
        String json = list("?search=" + marker + "&size=100", employeeToken);
        // default sort is newest-first; all four were reported by employee1
        assertThat(content(json)).containsExactly(closedHigh, resolvedMedium,
                inProgressLow, openCritical);
    }

    private List<String> tickets(String query) throws Exception {
        return content(list(query));
    }

    private String list(String query) throws Exception {
        return list(query, adminToken);
    }

    private String list(String query, String token) throws Exception {
        return mockMvc.perform(get("/api/incidents" + query)
                        .header("Authorization", IncidentTestSupport.bearer(token)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static List<String> content(String json) {
        return com.jayway.jsonpath.JsonPath.read(json, "$.content[*].ticketNumber");
    }

    private static Object read(String json, String path) {
        return com.jayway.jsonpath.JsonPath.read(json, path);
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
