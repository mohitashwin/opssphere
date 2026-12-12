package com.opssphere.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Login rate limiting with a low threshold (separate application context):
 * max 3 failures per email|IP within the window, then 429.
 * Each test uses its own seeded account so the in-memory counters cannot
 * interfere across test methods.
 */
@SpringBootTest(properties = "opssphere.security.login.max-attempts=3")
@AutoConfigureMockMvc
class LoginRateLimitTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void repeatedFailuresAreBlockedWith429() throws Exception {
        String email = "engineer1@opssphere.local";
        for (int i = 0; i < 3; i++) {
            failAttempt(email);
        }
        // even the correct password is refused while the window is blocked
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"DevPass!2026\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void successfulLoginResetsTheCounter() throws Exception {
        String email = "employee1@opssphere.local";
        failAttempt(email);
        failAttempt(email);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"DevPass!2026\"}"))
                .andExpect(status().isOk());

        // counter was cleared: two more failures are still allowed
        failAttempt(email);
        failAttempt(email);
    }

    private void failAttempt(String email) throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized());
    }
}
