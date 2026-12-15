package com.opssphere.idempotency;

import com.jayway.jsonpath.JsonPath;
import com.opssphere.incident.IncidentPriority;
import com.opssphere.incident.IncidentRepository;
import com.opssphere.security.JwtService;
import com.opssphere.support.IncidentTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 7 idempotency: replay, payload mismatch, release-on-failure and
 * concurrent same-key arbitration for POST /api/incidents.
 *
 * Each test uses its own unique key (claims are per key) and removes its
 * claims afterwards so runs never interfere with each other.
 */
@SpringBootTest
@AutoConfigureMockMvc
class IdempotencyTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private com.opssphere.user.UserRepository userRepository;
    @Autowired
    private IncidentRepository incidentRepository;
    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;

    private String adminToken;
    private long categoryId;
    private final IncidentTestSupport.TicketLog created = new IncidentTestSupport.TicketLog();
    private final List<String> usedKeys = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = jwtService.createAccessToken(
                com.opssphere.security.UserPrincipal.from(
                        userRepository.findByEmail("admin@opssphere.local").orElseThrow()));
        categoryId = IncidentTestSupport.categoryIdByName(mockMvc, adminToken, "Network");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
        long adminId = userRepository.findByEmail("admin@opssphere.local").orElseThrow().getId();
        for (String key : usedKeys) {
            idempotencyKeyRepository
                    .findByUserIdAndOperationAndIdempotencyKey(adminId, "INCIDENT_CREATE", key)
                    .ifPresent(idempotencyKeyRepository::delete);
        }
        usedKeys.clear();
    }

    private String newKey() {
        String key = "idem-" + UUID.randomUUID();
        usedKeys.add(key);
        return key;
    }

    private String body(String title, long categoryId) {
        return "{\"title\":\"" + title + "\",\"description\":\"Idempotency test incident\","
                + "\"priority\":\"" + IncidentPriority.MEDIUM + "\","
                + "\"categoryId\":" + categoryId + "}";
    }

    private MvcResult postCreate(String key, String json) throws Exception {
        var request = post("/api/incidents")
                .header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json);
        if (key != null) {
            request = request.header("Idempotency-Key", key);
        }
        return mockMvc.perform(request).andReturn();
    }

    @Test
    void replayReturnsTheStoredResponseWithoutCreatingADuplicate() throws Exception {
        String key = newKey();
        MvcResult first = postCreate(key, body("Idempotent incident", categoryId));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        String ticket = JsonPath.read(first.getResponse().getContentAsString(), "$.ticketNumber");
        created.add(ticket);

        long afterFirst = countWithTitle("Idempotent incident");

        MvcResult second = postCreate(key, body("Idempotent incident", categoryId));
        assertThat(second.getResponse().getStatus()).isEqualTo(201);
        String replayedTicket = JsonPath.read(second.getResponse().getContentAsString(), "$.ticketNumber");

        assertThat(replayedTicket).isEqualTo(ticket);
        assertThat(countWithTitle("Idempotent incident")).isEqualTo(afterFirst);
    }

    @Test
    void sameKeyDifferentPayloadConflicts() throws Exception {
        String key = newKey();
        MvcResult first = postCreate(key, body("Payload A", categoryId));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        created.add((String) JsonPath.read(first.getResponse().getContentAsString(), "$.ticketNumber"));

        MvcResult second = postCreate(key, body("Payload B completely different", categoryId));
        assertThat(second.getResponse().getStatus()).isEqualTo(409);
        assertThat((String) JsonPath.read(second.getResponse().getContentAsString(), "$.code"))
                .isEqualTo("IDEMPOTENCY_PAYLOAD_MISMATCH");
    }

    @Test
    void withoutAKeyEveryCreateIsANewIncident() throws Exception {
        MvcResult first = postCreate(null, body("No key incident", categoryId));
        MvcResult second = postCreate(null, body("No key incident", categoryId));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(second.getResponse().getStatus()).isEqualTo(201);
        String t1 = JsonPath.read(first.getResponse().getContentAsString(), "$.ticketNumber");
        String t2 = JsonPath.read(second.getResponse().getContentAsString(), "$.ticketNumber");
        created.add(t1);
        created.add(t2);
        assertThat(t1).isNotEqualTo(t2);
    }

    @Test
    void failedAttemptReleasesTheKeyForARetry() throws Exception {
        String key = newKey();
        // Invalid category fails inside the work AFTER the claim was taken.
        MvcResult failed = postCreate(key, body("Will fail", 999_999L));
        assertThat(failed.getResponse().getStatus()).isIn(400, 404);

        // Same key, valid payload must succeed: the failed claim was released
        // (otherwise a persisted row would cause a mismatch or replay).
        MvcResult retry = postCreate(key, body("Will succeed after failure", categoryId));
        assertThat(retry.getResponse().getStatus()).isEqualTo(201);
        created.add((String) JsonPath.read(retry.getResponse().getContentAsString(), "$.ticketNumber"));
    }

    @Test
    void concurrentIdenticalRequestsCreateExactlyOneIncident() throws Exception {
        String key = newKey();
        String json = body("Concurrent idempotent", categoryId);
        int callers = 2;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            var futures = java.util.stream.IntStream.range(0, callers)
                    .mapToObj(i -> pool.submit(() -> {
                        start.await();
                        MvcResult result = postCreate(key, json);
                        return result.getResponse().getStatus() + ":"
                                + result.getResponse().getContentAsString();
                    }))
                    .toList();
            start.countDown();

            List<String> outcomes = java.util.stream.IntStream.range(0, callers)
                    .mapToObj(i -> {
                        try {
                            return futures.get(i).get(60, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .toList();

            Set<String> tickets = outcomes.stream()
                    .filter(o -> o.startsWith("201:"))
                    .map(o -> (String) JsonPath.read(o.substring(4), "$.ticketNumber"))
                    .collect(Collectors.toSet());
            Set<Integer> statuses = outcomes.stream()
                    .map(o -> Integer.parseInt(o.substring(0, o.indexOf(':'))))
                    .collect(Collectors.toSet());

            // Exactly one incident exists regardless of interleaving.
            assertThat(tickets).hasSize(1);
            created.add(tickets.iterator().next());
            // Loser either replays the winner's 201 or gets IN_PROGRESS 409.
            assertThat(statuses).isSubsetOf(201, 409);
            assertThat(countWithTitle("Concurrent idempotent")).isEqualTo(1);

            outcomes.stream()
                    .filter(o -> o.startsWith("409:"))
                    .forEach(o -> assertThat((String) JsonPath.read(o.substring(4), "$.code"))
                            .isEqualTo("IDEMPOTENCY_IN_PROGRESS"));
        } finally {
            pool.shutdownNow();
        }
    }

    private long countWithTitle(String title) {
        return incidentRepository.findAll().stream()
                .filter(i -> title.equals(i.getTitle()))
                .count();
    }
}
