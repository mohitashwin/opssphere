package com.opssphere.security;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 8 monitoring auth: file-based Prometheus scrape token.
 * The token lives only in a mounted file (docker secret), never in Git.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ActuatorScrapeTokenFilterTest {

    private static final String TOKEN = "test-scrape-token-" + UUID.randomUUID();
    private static Path tokenFile;

    static {
        try {
            tokenFile = Files.createTempFile("opssphere-scrape-", ".token");
            Files.writeString(tokenFile, TOKEN);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void scrapeTokenProps(DynamicPropertyRegistry registry) {
        registry.add("opssphere.actuator.scrape-token-file", () -> tokenFile.toString());
    }

    @AfterAll
    static void cleanup() throws IOException {
        Files.deleteIfExists(tokenFile);
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void validScrapeTokenCanReadPrometheusMetrics() throws Exception {
        mockMvc.perform(get("/actuator/prometheus")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk());
    }

    @Test
    void wrongScrapeTokenIsRejected() throws Exception {
        mockMvc.perform(get("/actuator/prometheus")
                        .header("Authorization", "Bearer wrong-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingScrapeTokenIsRejected() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized());
    }
}
