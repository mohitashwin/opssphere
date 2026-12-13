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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * API documentation kill-switch (production default: docs disabled).
 * Enabled context: /v3/api-docs and Swagger UI are public and carry the
 * bearer scheme + incident paths.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ApiDocsTest {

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
    void apiDocsArePublicWhenEnabled() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.paths./api/incidents").exists())
                .andExpect(jsonPath("$.paths./api/incidents/{ticketNumber}/transition").exists());
    }

    @Test
    void standardErrorResponsesAreDocumented() throws Exception {
        String json = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(json)
                .contains("\"401\"")
                .contains("\"403\"")
                .contains("\"409\"");
    }

    @Test
    void swaggerUiIsServedWhenEnabled() throws Exception {
        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());
    }

    @Test
    void malformedBearerTokenStillRejectedEvenOnPublicDocs() throws Exception {
        // permitAll skips the authorization check, but the resource-server
        // filter still validates any presented (malformed) bearer token
        mockMvc.perform(get("/v3/api-docs").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
    }
}
