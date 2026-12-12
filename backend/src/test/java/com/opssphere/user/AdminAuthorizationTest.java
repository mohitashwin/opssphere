package com.opssphere.user;

import com.opssphere.support.AuthTestSupport;
import com.opssphere.support.AuthTestSupport.Session;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Role matrix for admin endpoints: anonymous 401, non-admin roles 403,
 * ADMIN 200 (REQUIREMENTS §3 permission matrix).
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminAuthorizationTest {

    @Autowired
    private MockMvc mockMvc;

    private Session adminSession;
    private Session engineerSession;
    private Session employeeSession;

    @BeforeAll
    void loginAll() throws Exception {
        adminSession = AuthTestSupport.login(mockMvc, "admin@opssphere.local", "DevPass!2026");
        engineerSession = AuthTestSupport.login(mockMvc, "engineer1@opssphere.local", "DevPass!2026");
        employeeSession = AuthTestSupport.login(mockMvc, "employee1@opssphere.local", "DevPass!2026");
    }

    @Test
    void anonymousIsRejectedWith401() throws Exception {
        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void employeeIsRejectedWith403() throws Exception {
        mockMvc.perform(get("/api/admin/users")
                        .header("Authorization", "Bearer " + employeeSession.accessToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void engineerIsRejectedWith403() throws Exception {
        mockMvc.perform(post("/api/admin/users")
                        .header("Authorization", "Bearer " + engineerSession.accessToken())
                        .contentType("application/json")
                        .content("{\"email\":\"x@test.local\",\"firstName\":\"X\",\"lastName\":\"Y\","
                                + "\"password\":\"Passw0rd!234\",\"roles\":[\"EMPLOYEE\"]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanListUsers() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/admin/users")
                        .header("Authorization", "Bearer " + adminSession.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(body)
                .doesNotContain("passwordHash")
                .doesNotContain("$2a$");
    }
}
