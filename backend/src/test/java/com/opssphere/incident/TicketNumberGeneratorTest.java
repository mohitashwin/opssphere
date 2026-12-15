package com.opssphere.incident;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit coverage for the counter-backed generator (format, padding, UTC day,
 * exhaustion). Concurrency and DB-backed sequencing are covered by
 * TicketGenerationTest against the real database.
 */
class TicketNumberGeneratorTest {

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);

    private final Clock fixedClock = Clock.fixed(
            Instant.parse("2026-12-12T09:30:00Z"), ZoneOffset.UTC);

    private final TicketNumberGenerator generator = new TicketNumberGenerator(jdbcTemplate, fixedClock);

    private void givenNextSeq(LocalDate day, int seq) {
        when(jdbcTemplate.queryForObject(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(Integer.class),
                org.mockito.ArgumentMatchers.eq(day.toString())))
                .thenReturn(seq);
    }

    @Test
    void formatsTicketAsIncDateSequence() {
        givenNextSeq(LocalDate.parse("2026-12-12"), 1);

        assertThat(generator.next()).isEqualTo("INC-20261212-0001");
    }

    @Test
    void sequenceIsZeroPaddedToFourDigits() {
        givenNextSeq(LocalDate.parse("2026-12-12"), 13);

        assertThat(generator.next()).isEqualTo("INC-20261212-0013");
    }

    @Test
    void fourDigitPaddingHoldsForLargeCounts() {
        givenNextSeq(LocalDate.parse("2026-12-12"), 9999);

        assertThat(generator.next()).isEqualTo("INC-20261212-9999");
    }

    @Test
    void usesUtcDateForThePrefix() {
        Clock lateEvening = Clock.fixed(
                Instant.parse("2026-12-31T23:59:59Z"), ZoneOffset.UTC);
        TicketNumberGenerator newYearEve = new TicketNumberGenerator(jdbcTemplate, lateEvening);
        givenNextSeq(LocalDate.parse("2026-12-31"), 1);

        assertThat(newYearEve.next()).isEqualTo("INC-20261231-0001");
    }

    @Test
    void exhaustedSequenceFailsLoudlyInsteadOfBreakingFormat() {
        givenNextSeq(LocalDate.parse("2026-12-12"), 10_000);

        assertThatThrownBy(() -> generator.next())
                .isInstanceOf(TicketNumberGenerator.TicketSequenceExhaustedException.class);
    }
}
