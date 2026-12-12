package com.opssphere.support;

import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Shared helpers for authentication flow tests. */
public final class AuthTestSupport {

    public static final String REFRESH_COOKIE = "opssphere_refresh";
    public static final String REQUESTED_WITH = "X-Requested-With";
    public static final String REQUESTED_WITH_VALUE = "XMLHttpRequest";

    public record Session(String accessToken, Cookie refreshCookie) {
    }

    private AuthTestSupport() {
    }

    public static Session login(MockMvc mockMvc, String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType("application/json")
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn();
        Cookie cookie = result.getResponse().getCookie(REFRESH_COOKIE);
        if (cookie == null) {
            throw new IllegalStateException("Expected refresh cookie was not set");
        }
        return new Session(com.jayway.jsonpath.JsonPath.read(
                result.getResponse().getContentAsString(), "$.accessToken"), cookie);
    }
}
