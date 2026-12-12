package com.opssphere.user;

import com.opssphere.support.AuthTestSupport;
import com.opssphere.support.AuthTestSupport.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Admin user management: creation, listing, enable/disable, role changes,
 * duplicate email 409, validation 400, last-admin protection.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UserManagementTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    private Session admin;
    private final List<String> createdEmails = new java.util.ArrayList<>();

    @BeforeAll
    void loginAdmin() throws Exception {
        admin = AuthTestSupport.login(mockMvc, "admin@opssphere.local", "DevPass!2026");
    }

    @AfterEach
    void cleanup() {
        createdEmails.forEach(email -> userRepository.findByEmail(email).ifPresent(userRepository::delete));
        createdEmails.clear();
    }

    @Test
    void createReturnsUserWithoutSecretMaterial() throws Exception {
        String email = newEmail();

        mockMvc.perform(post("/api/admin/users")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content(body(email, "Passw0rd!234", List.of("EMPLOYEE"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.roles[0]").value("EMPLOYEE"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());

        createdEmails.add(email);
        String response = mockMvc.perform(get("/api/admin/users")
                        .param("search", email)
                        .header("Authorization", "Bearer " + admin.accessToken()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("$2a$").doesNotContain("passwordHash");
    }

    @Test
    void duplicateEmailReturns409() throws Exception {
        mockMvc.perform(post("/api/admin/users")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content(body("admin@opssphere.local", "Passw0rd!234", List.of("EMPLOYEE"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_EMAIL"));
    }

    @Test
    void weakPasswordReturns400WithFieldErrors() throws Exception {
        String email = newEmail();
        mockMvc.perform(post("/api/admin/users")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content(body(email, "short", List.of("EMPLOYEE"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'password')]").exists());
    }

    @Test
    void unknownRoleReturns400() throws Exception {
        String email = newEmail();
        mockMvc.perform(post("/api/admin/users")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content(body(email, "Passw0rd!234", List.of("SUPERUSER"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_ROLE"));
    }

    @Test
    void disableAndReenableUser() throws Exception {
        String email = newEmail();
        long id = create(email);

        mockMvc.perform(patch("/api/admin/users/" + id + "/enabled")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        mockMvc.perform(patch("/api/admin/users/" + id + "/enabled")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));
    }

    @Test
    void lastEnabledAdminCannotBeDisabled() throws Exception {
        long adminId = userRepository.findByEmail("admin@opssphere.local").orElseThrow().getId();

        mockMvc.perform(patch("/api/admin/users/" + adminId + "/enabled")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content("{\"enabled\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_ADMIN"));

        assertThat(userRepository.findById(adminId).orElseThrow().isEnabled())
                .as("admin account must remain enabled")
                .isTrue();
    }

    @Test
    void adminRoleCannotBeRemovedFromLastAdmin() throws Exception {
        long adminId = userRepository.findByEmail("admin@opssphere.local").orElseThrow().getId();

        mockMvc.perform(put("/api/admin/users/" + adminId + "/roles")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content("{\"roles\":[\"EMPLOYEE\"]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_ADMIN"));

        assertThat(userRepository.findById(adminId).orElseThrow().hasRole("ADMIN")).isTrue();
    }

    @Test
    void rolesCanBeChangedForRegularUser() throws Exception {
        String email = newEmail();
        long id = create(email);

        mockMvc.perform(put("/api/admin/users/" + id + "/roles")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content("{\"roles\":[\"ENGINEER\",\"EMPLOYEE\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "ENGINEER", "EMPLOYEE")));
    }

    private int create(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/admin/users")
                        .header("Authorization", "Bearer " + admin.accessToken())
                        .contentType("application/json")
                        .content(body(email, "Passw0rd!234", List.of("EMPLOYEE"))))
                .andExpect(status().isCreated())
                .andReturn();
        createdEmails.add(email);
        return (int) com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private String body(String email, String password, List<String> roles) {
        String roleJson = roles.stream().map(r -> "\"" + r + "\"").reduce((a, b) -> a + "," + b).orElse("");
        return "{\"email\":\"" + email + "\",\"firstName\":\"Test\",\"lastName\":\"User\","
                + "\"password\":\"" + password + "\",\"roles\":[" + roleJson + "]}";
    }

    private String newEmail() {
        return "umtest-" + UUID.randomUUID() + "@test.local";
    }

    private String auth() {
        return "Authorization: Bearer " + admin.accessToken();
    }
}
