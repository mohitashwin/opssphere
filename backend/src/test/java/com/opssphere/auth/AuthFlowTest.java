package com.opssphere.auth;

import com.opssphere.security.JwtService;
import com.opssphere.security.UserPrincipal;
import com.opssphere.support.AuthTestSupport;
import com.opssphere.support.AuthTestSupport.Session;
import com.opssphere.user.Role;
import com.opssphere.user.RoleRepository;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end auth flow: login, refresh rotation, reuse detection, logout,
 * disabled accounts, CSRF header requirement (REQUIREMENTS §4.1, ADR-002).
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuthFlowTest {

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

    private String createdEmail;

    @AfterEach
    void cleanup() {
        if (createdEmail != null) {
            userRepository.findByEmail(createdEmail).ifPresent(userRepository::delete);
            createdEmail = null;
        }
    }

    @Test
    void loginSucceedsAndSetsHardenedRefreshCookie() throws Exception {
        Session session = AuthTestSupport.login(mockMvc, "engineer1@opssphere.local", "DevPass!2026");

        assertNotNull(session.accessToken());
        Cookie cookie = session.refreshCookie();
        assertTrue(cookie.isHttpOnly(), "refresh cookie must be HttpOnly");
        assertEquals("/api/auth", cookie.getPath());
        assertFalse(cookie.getSecure(), "secure flag is env-driven (false in local dev)");
        assertEquals("opssphere_refresh", cookie.getName());

        User user = userRepository.findByEmail("engineer1@opssphere.local").orElseThrow();
        assertNotNull(user.getLastLoginAt(), "successful login must record last_login_at (V6)");
    }

    @Test
    void invalidCredentialsReturn401() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"engineer1@opssphere.local\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void disabledAccountReturns403() throws Exception {
        createdEmail = "disabled-" + UUID.randomUUID() + "@test.local";
        createEnabledUser(createdEmail, false);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + createdEmail + "\",\"password\":\"Passw0rd!234\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void refreshRotatesTokenAndOldCookieStopsWorking() throws Exception {
        Session first = AuthTestSupport.login(mockMvc, "employee1@opssphere.local", "DevPass!2026");

        MvcResult refreshed = mockMvc.perform(post("/api/auth/refresh")
                        .cookie(first.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();

        Cookie rotated = refreshed.getResponse().getCookie(AuthTestSupport.REFRESH_COOKIE);
        assertNotNull(rotated);
        assertNotEquals(first.refreshCookie().getValue(), rotated.getValue(),
                "refresh must rotate the cookie value");

        String newAccess = com.jayway.jsonpath.JsonPath.read(
                refreshed.getResponse().getContentAsString(), "$.accessToken");
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + newAccess))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("employee1@opssphere.local"));

        // old cookie is revoked now
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(first.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REFRESH_TOKEN_REUSE"));
    }

    @Test
    void reusingRevokedTokenRevokesWholeFamily() throws Exception {
        Session first = AuthTestSupport.login(mockMvc, "employee1@opssphere.local", "DevPass!2026");

        Cookie rotated = mockMvc.perform(post("/api/auth/refresh")
                        .cookie(first.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(AuthTestSupport.REFRESH_COOKIE);
        assertNotNull(rotated);

        // reuse of the original token -> family revoked
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(first.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("REFRESH_TOKEN_REUSE"));

        // the rotated token is dead too
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(rotated)
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesTokenAndClearsCookie() throws Exception {
        Session session = AuthTestSupport.login(mockMvc, "employee1@opssphere.local", "DevPass!2026");

        mockMvc.perform(post("/api/auth/logout")
                        .cookie(session.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isNoContent())
                .andExpect(result -> {
                    String setCookie = result.getResponse().getHeader("Set-Cookie");
                    assertNotNull(setCookie);
                    assertTrue(setCookie.contains("Max-Age=0"), "logout must clear the cookie: " + setCookie);
                    assertTrue(setCookie.contains("HttpOnly"));
                });

        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(session.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshRequiresRequestedWithHeader() throws Exception {
        Session session = AuthTestSupport.login(mockMvc, "employee1@opssphere.local", "DevPass!2026");

        mockMvc.perform(post("/api/auth/refresh").cookie(session.refreshCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_HEADER_REQUIRED"));

        mockMvc.perform(post("/api/auth/logout").cookie(session.refreshCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_HEADER_REQUIRED"));
    }

    @Test
    void refreshWithoutCookieReturns401() throws Exception {
        mockMvc.perform(post("/api/auth/refresh")
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    void disabledUserCannotRefresh() throws Exception {
        createdEmail = "refresh-disabled-" + UUID.randomUUID() + "@test.local";
        createEnabledUser(createdEmail, true);
        Session session = AuthTestSupport.login(mockMvc, createdEmail, "Passw0rd!234");

        User user = userRepository.findByEmail(createdEmail).orElseThrow();
        user.setEnabled(false);
        userRepository.save(user);

        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(session.refreshCookie())
                        .header(AuthTestSupport.REQUESTED_WITH, AuthTestSupport.REQUESTED_WITH_VALUE))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void meRequiresValidTokenAndReturnsOwnProfile() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized());

        Session session = AuthTestSupport.login(mockMvc, "admin@opssphere.local", "DevPass!2026");
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + session.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("admin@opssphere.local"))
                .andExpect(jsonPath("$.roles").value(org.hamcrest.Matchers.hasItem("ADMIN")));
    }

    @Test
    void malformedLoginBodyReturns400WithFieldErrors() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'password')]").exists())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'email')]").exists());
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        User admin = userRepository.findByEmail("admin@opssphere.local").orElseThrow();
        String expired = jwtService.createAccessToken(
                UserPrincipal.from(admin), Instant.now().minusSeconds(600));

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tamperedTokenIsRejected() throws Exception {
        Session session = AuthTestSupport.login(mockMvc, "admin@opssphere.local", "DevPass!2026");
        String token = session.accessToken();
        // tamper mid-token: trailing Base64url chars can carry masked padding bits
        int idx = token.length() / 2;
        char original = token.charAt(idx);
        String tampered = token.substring(0, idx) + (original == 'A' ? 'B' : 'A') + token.substring(idx + 1);

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + tampered))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer garbage.token.value"))
                .andExpect(status().isUnauthorized());
    }

    private void createEnabledUser(String email, boolean enabled) {
        User user = new User(email, passwordEncoder.encode("Passw0rd!234"), "Test", "User", enabled);
        Role employee = roleRepository.findByName("EMPLOYEE").orElseThrow();
        user.getRoles().add(employee);
        userRepository.save(user);
    }
}
