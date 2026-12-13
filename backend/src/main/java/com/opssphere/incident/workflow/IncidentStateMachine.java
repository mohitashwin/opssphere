package com.opssphere.incident.workflow;

import com.opssphere.incident.IncidentStatus;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Central validation of the T1–T7 transition table (REQUIREMENTS §5).
 * Pair legality ONLY — actor roles, the 72h reopen window and extra
 * conditions (assignee, resolution note) are enforced by the service layer.
 *
 * Adapted from the reviewed exercise: enum moved to top level so entities
 * can share it; ALLOWED uses getOrDefault so a future status that is added
 * to the enum without a map entry fails closed (illegal) instead of NPE.
 */
@Component
public class IncidentStateMachine {

    private static final Map<IncidentStatus, Set<IncidentStatus>> ALLOWED = Map.of(
            IncidentStatus.OPEN,
            Set.of(IncidentStatus.ASSIGNED),

            IncidentStatus.ASSIGNED,
            Set.of(IncidentStatus.OPEN,
                   IncidentStatus.IN_PROGRESS),

            IncidentStatus.IN_PROGRESS,
            Set.of(IncidentStatus.RESOLVED),

            IncidentStatus.RESOLVED,
            Set.of(IncidentStatus.IN_PROGRESS,
                   IncidentStatus.CLOSED),

            IncidentStatus.CLOSED,
            Set.of(IncidentStatus.OPEN));

    /** Empty = legal; present = human-readable reason the transition is rejected. */
    public Optional<String> validate(IncidentStatus from, IncidentStatus to) {
        if (from == null || to == null) {
            return Optional.of("Status cannot be null");
        }
        if (ALLOWED.getOrDefault(from, Set.of()).contains(to)) {
            return Optional.empty();
        }
        return Optional.of("Invalid transition from " + from + " to " + to);
    }

    /** String overload: strict uppercase status names (documented choice). */
    public Optional<String> validate(String from, String to) {
        if (from == null || to == null) {
            return Optional.of("Status cannot be null");
        }
        try {
            return validate(IncidentStatus.valueOf(from), IncidentStatus.valueOf(to));
        } catch (IllegalArgumentException e) {
            return Optional.of("Unknown incident status");
        }
    }

    public Set<IncidentStatus> allowedTargets(IncidentStatus from) {
        if (from == null) {
            return Set.of();
        }
        return ALLOWED.getOrDefault(from, Set.of());
    }
}
