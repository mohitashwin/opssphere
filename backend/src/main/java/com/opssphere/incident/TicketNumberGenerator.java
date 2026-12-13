package com.opssphere.incident;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Ticket numbers: INC-&lt;YYYYMMDD&gt;-&lt;4-digit daily sequence&gt;
 * (REQUIREMENTS §8, DATABASE_DESIGN §2.2). The unique constraint on
 * ticket_number is the correctness guarantee; the service retries the whole
 * insert on a rare collision.
 */
@Component
public class TicketNumberGenerator {

    static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final IncidentRepository incidentRepository;
    private final Clock clock;

    public TicketNumberGenerator(IncidentRepository incidentRepository, Clock clock) {
        this.incidentRepository = incidentRepository;
        this.clock = clock;
    }

    public String next() {
        String prefix = "INC-" + LocalDate.now(clock).format(DATE_FORMAT) + "-";
        long sequence = incidentRepository.countByTicketPrefix(prefix) + 1;
        return prefix + String.format("%04d", sequence);
    }
}
