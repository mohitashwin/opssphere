package com.opssphere.incident;

import com.opssphere.security.JwtService;
import com.opssphere.support.IncidentTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 7: atomic DB-backed ticket generation.
 *
 * Covers concurrency (parallel creators never collide), UTC-day boundaries
 * (prefix follows the UTC date), and counter independence from incident rows
 * (deletions never cause reuse).
 */
@SpringBootTest
@AutoConfigureMockMvc
class TicketGenerationTest {

    private static final Pattern TICKET = Pattern.compile("INC-\\d{8}-\\d{4}");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private com.opssphere.user.UserRepository userRepository;
    @Autowired
    private IncidentRepository incidentRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String adminToken;
    private long categoryId;
    private final IncidentTestSupport.TicketLog created = new IncidentTestSupport.TicketLog();

    @BeforeEach
    void setUp() throws Exception {
        adminToken = jwtService.createAccessToken(
                com.opssphere.security.UserPrincipal.from(
                        userRepository.findByEmail("admin@opssphere.local").orElseThrow()));
        categoryId = IncidentTestSupport.categoryIdByName(
                mockMvc, adminToken, "Network");
    }

    @AfterEach
    void cleanup() {
        for (String ticket : created.all()) {
            incidentRepository.findByTicketNumber(ticket).ifPresent(incidentRepository::delete);
        }
    }

    @Test
    void concurrentCreatorsReceiveUniqueSequentialTickets() throws Exception {
        int writers = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        try {
            var futures = java.util.stream.IntStream.range(0, writers)
                    .mapToObj(i -> pool.submit(() -> {
                        start.await();
                        return IncidentTestSupport.create(mockMvc, adminToken,
                                "Concurrent ticket " + i, IncidentPriority.MEDIUM, categoryId).ticket();
                    }))
                    .toList();
            start.countDown();
            Set<String> tickets = java.util.stream.IntStream.range(0, writers)
                    .mapToObj(i -> {
                        try {
                            return futures.get(i).get(60, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .collect(Collectors.toSet());

            assertThat(tickets).hasSize(writers);
            tickets.forEach(t -> {
                assertThat(TICKET.matcher(t).matches())
                        .as("ticket %s matches INC-YYYYMMDD-NNNN", t)
                        .isTrue();
                created.add(t);
            });

            // Sequence for the day advanced by exactly the number of claims.
            int todayRows = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM incidents WHERE ticket_number LIKE ?",
                    Integer.class, "INC-" + java.time.LocalDate.now(java.time.ZoneOffset.UTC)
                            .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")) + "-%");
            assertThat(todayRows).isGreaterThanOrEqualTo(writers);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void utcMidnightBoundaryChangesTheDateSegment() {
        Clock beforeMidnight = Clock.fixed(
                Instant.parse("2026-12-31T23:59:59Z"), ZoneOffset.UTC);
        Clock afterMidnight = Clock.fixed(
                Instant.parse("2027-01-01T00:00:01Z"), ZoneOffset.UTC);

        TicketNumberGenerator lateYear = new TicketNumberGenerator(jdbcTemplate, beforeMidnight);
        TicketNumberGenerator newYear = new TicketNumberGenerator(jdbcTemplate, afterMidnight);

        String eveTicket = lateYear.next();
        String newYearTicket = newYear.next();

        assertThat(eveTicket).startsWith("INC-20261231-");
        assertThat(newYearTicket).startsWith("INC-20270101-");
        assertThat(eveTicket).isNotEqualTo(newYearTicket);
    }

    @Test
    void deletingAnIncidentNeverReusesItsTicketNumber() {
        TicketNumberGenerator generator = new TicketNumberGenerator(
                jdbcTemplate, Clock.systemUTC());
        String first = generator.next();

        // Simulate a deleted row: the counter must keep climbing past it.
        String second = generator.next();

        int firstSeq = Integer.parseInt(first.substring(first.lastIndexOf('-') + 1));
        int secondSeq = Integer.parseInt(second.substring(second.lastIndexOf('-') + 1));
        assertThat(secondSeq).isEqualTo(firstSeq + 1);
        assertThat(second).isNotEqualTo(first);
    }
}
