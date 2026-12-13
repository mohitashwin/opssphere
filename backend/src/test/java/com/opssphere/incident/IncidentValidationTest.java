package com.opssphere.incident;

import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.support.IncidentTestSupport;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Request validation contract: 400 VALIDATION_ERROR with fieldErrors for bean
 * validation, 400 with domain codes for business validation, 401 when
 * anonymous (ARCHITECTURE §7).
 */
@SpringBootTest
@AutoConfigureMockMvc
class IncidentValidationTest {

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

    @Test
    void createWithMissingFieldsReturns400WithFieldErrors() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'title')]").exists())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'description')]").exists())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'priority')]").exists())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'categoryId')]").exists());
    }

    @Test
    void createWithBlankTitleReturns400() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \",\"description\":\"x\","
                                + "\"priority\":\"LOW\",\"categoryId\":" + categoryId + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'title')]").exists());
    }

    @Test
    void unknownCategoryReturns400InvalidCategory() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Bad category\",\"description\":\"x\","
                                + "\"priority\":\"LOW\",\"categoryId\":999999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CATEGORY"));
    }

    @Test
    void unknownStatusInTransitionReturns400InvalidStatus() throws Exception {
        var view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Bad status", IncidentPriority.LOW, categoryId);
        created.add(view);

        mockMvc.perform(post("/api/incidents/" + view.ticket() + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"MAGIC_STATE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS"));
    }

    @Test
    void blankTransitionTargetReturns400() throws Exception {
        var view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Blank target", IncidentPriority.LOW, categoryId);
        created.add(view);

        mockMvc.perform(post("/api/incidents/" + view.ticket() + "/transition")
                        .header("Authorization", IncidentTestSupport.bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"to\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void commentWithEmptyBodyReturns400() throws Exception {
        var view = IncidentTestSupport.create(
                mockMvc, employeeToken, "Comment validation", IncidentPriority.LOW, categoryId);
        created.add(view);

        mockMvc.perform(post("/api/incidents/" + view.ticket() + "/comments")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'body')]").exists());
    }

    @Test
    void anonymousCreateReturns401() throws Exception {
        mockMvc.perform(post("/api/incidents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"anon\",\"description\":\"x\","
                                + "\"priority\":\"LOW\",\"categoryId\":" + categoryId + "}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void categoryListRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/categories"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/categories")
                        .header("Authorization", IncidentTestSupport.bearer(employeeToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == 'Hardware')]").exists());
    }

    private String token(String email) {
        User user = userRepository.findByEmail(email).orElseThrow();
        return jwtService.createAccessToken(UserPrincipal.from(user));
    }
}
