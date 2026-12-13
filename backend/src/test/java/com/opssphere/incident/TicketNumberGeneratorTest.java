package com.opssphere.incident;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TicketNumberGeneratorTest {

    private final IncidentRepository repository = mock(IncidentRepository.class);

    private final Clock fixedClock = Clock.fixed(
            Instant.parse("2026-12-12T09:30:00Z"), ZoneOffset.UTC);

    private final TicketNumberGenerator generator = new TicketNumberGenerator(repository, fixedClock);

    @Test
    void formatsTicketAsIncDateSequence() {
        when(repository.countByTicketPrefix("INC-20261212-")).thenReturn(0L);

        assertThat(generator.next()).isEqualTo("INC-20261212-0001");
    }

    @Test
    void sequenceIsCountPlusOneAndZeroPadded() {
        when(repository.countByTicketPrefix("INC-20261212-")).thenReturn(12L);

        assertThat(generator.next()).isEqualTo("INC-20261212-0013");
    }

    @Test
    void fourDigitPaddingHoldsForLargeCounts() {
        when(repository.countByTicketPrefix("INC-20261212-")).thenReturn(9998L);

        assertThat(generator.next()).isEqualTo("INC-20261212-9999");
    }

    @Test
    void usesUtcDateForThePrefix() {
        Clock lateEvening = Clock.fixed(
                Instant.parse("2026-12-31T23:59:59Z"), ZoneOffset.UTC);
        TicketNumberGenerator newYearEve = new TicketNumberGenerator(repository, lateEvening);
        when(repository.countByTicketPrefix("INC-20261231-")).thenReturn(0L);

        assertThat(newYearEve.next()).isEqualTo("INC-20261231-0001");
    }
}
