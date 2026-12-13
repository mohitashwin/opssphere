package com.opssphere;

import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kill-switch OFF (separate application context): the security permit rules
 * for /v3/api-docs and /swagger-ui/** are removed (anonymous → 401) and
 * springdoc itself serves nothing (authenticated → 404).
 */
@SpringBootTest(properties = "opssphere.api-docs.enabled=false")
@AutoConfigureMockMvc
class ApiDocsDisabledTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;

    private String employeeToken;

    @BeforeEach
    void setUp() {
        User employee = userRepository.findByEmail("employee1@opssphere.local").orElseThrow();
        employeeToken = jwtService.createAccessToken(UserPrincipal.from(employee));
    }

    @Test
    void anonymousApiDocsCallIsRejected() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedApiDocsCallReturns404() throws Exception {
        mockMvc.perform(get("/v3/api-docs")
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void swaggerUiIsNotServed() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html")
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void healthAndBusinessApisAreUnaffectedByTheKillSwitch() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/incidents")
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(status().isOk());
    }
}
