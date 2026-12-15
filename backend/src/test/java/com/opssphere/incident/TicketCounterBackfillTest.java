package com.opssphere.incident;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import com.opssphere.user.User;
import com.opssphere.user.UserRepository;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 8 reliability: {@code V11__ticket_counter_backfill} must derive the
 * counter from tickets that already exist (pre-V9/restored databases), so
 * the generator never restarts a day at 0001 and collides with the unique
 * constraint on {@code incidents.ticket_number}.
 */
@SpringBootTest
class TicketCounterBackfillTest {

    private static final LocalDate FAR_DAY = LocalDate.of(2031, 5, 15);
    private static final String FAR_TICKET = "INC-20310515-0042";

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private CategoryRepository categoryRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private SlaPolicyRepository slaPolicyRepository;
    @Autowired
    private IncidentRepository incidentRepository;

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM incidents WHERE ticket_number = ?", FAR_TICKET);
        jdbcTemplate.update("DELETE FROM ticket_counters WHERE day = ?", java.sql.Date.valueOf(FAR_DAY));
    }

    @Test
    void backfillDerivesCounterFromExistingTicketsAndGeneratorContinues() throws IOException {
        // Clean slate (idempotent re-runs).
        cleanup();

        Category category = categoryRepository.findByNameAndActiveTrue("Hardware").orElseThrow();
        User reporter = userRepository.findByEmail("admin@opssphere.local").orElseThrow();
        SlaPolicy policy = slaPolicyRepository.findByPriorityAndActiveTrue(IncidentPriority.HIGH).orElseThrow();
        Instant createdAt = Instant.parse("2031-05-15T10:00:00Z");

        Incident existing = new Incident(
                FAR_TICKET, "Backfill fixture", "Backfill fixture",
                IncidentStatus.OPEN, IncidentPriority.HIGH, category, reporter,
                policy, createdAt.plusSeconds(3600), createdAt.plusSeconds(3600));
        existing.setCreatedAt(createdAt);
        existing.setUpdatedAt(createdAt);
        incidentRepository.saveAndFlush(existing);

        // Sanity: no counter row exists for the day yet.
        Integer before = jdbcTemplate.query(
                "SELECT next_seq FROM ticket_counters WHERE day = ?",
                rs -> rs.next() ? rs.getInt(1) : null, java.sql.Date.valueOf(FAR_DAY));
        assertThat(before).isNull();

        // Run the actual V11 migration SQL from the classpath.
        String sql;
        try (InputStream in = getClass().getResourceAsStream("/db/migration/V11__ticket_counter_backfill.sql")) {
            assertThat(in).isNotNull();
            sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        jdbcTemplate.execute(sql);

        Integer after = jdbcTemplate.queryForObject(
                "SELECT next_seq FROM ticket_counters WHERE day = ?", Integer.class,
                java.sql.Date.valueOf(FAR_DAY));
        assertThat(after).isEqualTo(42);

        // Re-running must not lower the counter (GREATEST / ON CONFLICT).
        jdbcTemplate.update("UPDATE ticket_counters SET next_seq = 99 WHERE day = ?",
                java.sql.Date.valueOf(FAR_DAY));
        jdbcTemplate.execute(sql);
        Integer second = jdbcTemplate.queryForObject(
                "SELECT next_seq FROM ticket_counters WHERE day = ?", Integer.class,
                java.sql.Date.valueOf(FAR_DAY));
        assertThat(second).isEqualTo(99);

        // The generator continues past the existing ticket — no collision.
        TicketNumberGenerator generator = new TicketNumberGenerator(
                jdbcTemplate, Clock.fixed(FAR_DAY.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneOffset.UTC));
        jdbcTemplate.update("UPDATE ticket_counters SET next_seq = 42 WHERE day = ?",
                java.sql.Date.valueOf(FAR_DAY));
        assertThat(generator.next()).isEqualTo("INC-20310515-0043");
        String again = generator.next();
        assertThat(again).isEqualTo("INC-20310515-0044");
        // The unique constraint is the final backstop.
        Integer collisions = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM incidents WHERE ticket_number IN (?, ?)",
                Integer.class, "INC-20310515-0043", "INC-20310515-0044");
        assertThat(collisions).isZero();
    }
}
