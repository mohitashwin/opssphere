package com.opssphere.incident;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Ticket numbers: INC-&lt;YYYYMMDD&gt;-&lt;4-digit daily sequence&gt;
 * (REQUIREMENTS §8, DATABASE_DESIGN §2.2).
 *
 * Phase 7: the sequence comes from the {@code ticket_counters} table via an
 * atomic {@code INSERT … ON CONFLICT DO UPDATE … RETURNING} upsert — one row
 * per UTC day, row lock serializes concurrent creators, and the sequence is
 * independent of incident rows, so deletions can never cause reuse. The
 * unique constraint on {@code ticket_number} remains as a backstop.
 */
@Component
public class TicketNumberGenerator {

    static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private static final String NEXT_SEQ_SQL = """
            INSERT INTO ticket_counters (day, next_seq)
            VALUES (?::date, 1)
            ON CONFLICT (day) DO UPDATE SET next_seq = ticket_counters.next_seq + 1
            RETURNING next_seq
            """;

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public TicketNumberGenerator(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    /**
     * Allocates the next ticket number for the current UTC day.
     *
     * @throws TicketSequenceExhaustedException when the daily sequence
     *         exceeds the 4-digit format (9999)
     */
    public String next() {
        LocalDate day = LocalDate.now(clock);
        Integer seq = jdbcTemplate.queryForObject(NEXT_SEQ_SQL, Integer.class, day.toString());
        if (seq == null || seq > 9999) {
            throw new TicketSequenceExhaustedException(day);
        }
        return "INC-" + day.format(DATE_FORMAT) + "-" + String.format("%04d", seq);
    }

    /** Daily sequence exhausted the INC-YYYYMMDD-NNNN format. */
    public static class TicketSequenceExhaustedException extends RuntimeException {
        public TicketSequenceExhaustedException(LocalDate day) {
            super("Ticket sequence exhausted for " + day);
        }
    }
}
