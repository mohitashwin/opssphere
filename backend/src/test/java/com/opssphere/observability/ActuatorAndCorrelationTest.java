package com.opssphere.observability;

import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 7 observability security + correlation IDs:
 * health/info stay public, metrics/prometheus are ADMIN-only, and every
 * response carries a (validated) X-Request-Id echoed from or generated for
 * the caller.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ActuatorAndCorrelationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private UserRepository userRepository;

    private String adminToken;
    private String employeeToken;

    @BeforeEach
    void setUp() {
        adminToken = jwtService.createAccessToken(UserPrincipal.from(
                userRepository.findByEmail("admin@opssphere.local").orElseThrow()));
        employeeToken = jwtService.createAccessToken(UserPrincipal.from(
                userRepository.findByEmail("employee1@opssphere.local").orElseThrow()));
    }

    @Test
    void healthStaysPublicForLoadBalancers() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void metricsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void metricsRejectNonAdmins() throws Exception {
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + employeeToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void metricsAreAvailableToAdmins() throws Exception {
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.names").isArray());
    }

    @Test
    void prometheusEndpointIsAdminOnlyAndServesText() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .contains("# TYPE"));
    }

    @Test
    void validCallerSuppliedRequestIdIsEchoed() throws Exception {
        mockMvc.perform(get("/api/categories")
                        .header("Authorization", "Bearer " + adminToken)
                        .header("X-Request-Id", "smoke-abc-123"))
                .andExpect(status().isOk())
                .andExpect(result -> assertThat(
                        result.getResponse().getHeader("X-Request-Id"))
                        .isEqualTo("smoke-abc-123"));
    }

    @Test
    void missingRequestIdIsGenerated() throws Exception {
        mockMvc.perform(get("/api/categories")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    String id = result.getResponse().getHeader("X-Request-Id");
                    assertThat(id).isNotBlank();
                    assertThat(id).matches("[0-9a-f-]{36}");
                });
    }

    @Test
    void unsafeCallerRequestIdIsReplaced() throws Exception {
        mockMvc.perform(get("/api/categories")
                        .header("Authorization", "Bearer " + adminToken)
                        .header("X-Request-Id", "bad id! with spaces and \"quotes\""))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    String id = result.getResponse().getHeader("X-Request-Id");
                    assertThat(id).isNotEqualTo("bad id! with spaces and \"quotes\"");
                    assertThat(id).matches("[0-9a-f-]{36}");
                });
    }
}
