package com.opssphere.incident.workflow;

import com.opssphere.incident.IncidentStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exhaustive matrix over the T1–T7 table (REQUIREMENTS §5): all 25
 * from/to pairs are asserted either legal or illegal, plus the null and
 * unknown-status guards of the string overload.
 */
class IncidentStateMachineTest {

    private final IncidentStateMachine stateMachine = new IncidentStateMachine();

    private static final Set<IncidentStatus> LEGAL_FROM_OPEN =
            Set.of(IncidentStatus.ASSIGNED);
    private static final Set<IncidentStatus> LEGAL_FROM_ASSIGNED =
            Set.of(IncidentStatus.OPEN, IncidentStatus.IN_PROGRESS);
    private static final Set<IncidentStatus> LEGAL_FROM_IN_PROGRESS =
            Set.of(IncidentStatus.RESOLVED);
    private static final Set<IncidentStatus> LEGAL_FROM_RESOLVED =
            Set.of(IncidentStatus.IN_PROGRESS, IncidentStatus.CLOSED);
    private static final Set<IncidentStatus> LEGAL_FROM_CLOSED =
            Set.of(IncidentStatus.OPEN);

    private static Set<IncidentStatus> legalTargets(IncidentStatus from) {
        return switch (from) {
            case OPEN -> LEGAL_FROM_OPEN;
            case ASSIGNED -> LEGAL_FROM_ASSIGNED;
            case IN_PROGRESS -> LEGAL_FROM_IN_PROGRESS;
            case RESOLVED -> LEGAL_FROM_RESOLVED;
            case CLOSED -> LEGAL_FROM_CLOSED;
        };
    }

    @ParameterizedTest
    @EnumSource(IncidentStatus.class)
    void fullTransitionMatrixMatchesSpecification(IncidentStatus from) {
        for (IncidentStatus to : IncidentStatus.values()) {
            boolean legal = legalTargets(from).contains(to);
            if (legal) {
                assertThat(stateMachine.validate(from, to))
                        .as("T-transition %s -> %s must be legal", from, to)
                        .isEmpty();
            } else {
                assertThat(stateMachine.validate(from, to))
                        .as("transition %s -> %s must be rejected", from, to)
                        .isPresent();
            }
        }
    }

    @Test
    void sameStatusIsNeverATransition() {
        for (IncidentStatus status : IncidentStatus.values()) {
            assertThat(stateMachine.validate(status, status)).isPresent();
        }
    }

    @Test
    void nullStatusesAreRejected() {
        assertThat(stateMachine.validate((IncidentStatus) null, IncidentStatus.OPEN)).isPresent();
        assertThat(stateMachine.validate(IncidentStatus.OPEN, (IncidentStatus) null)).isPresent();
        assertThat(stateMachine.validate((String) null, "OPEN")).isPresent();
        assertThat(stateMachine.validate("OPEN", (String) null)).isPresent();
    }

    @Test
    void stringOverloadMatchesEnumBehaviour() {
        assertThat(stateMachine.validate("OPEN", "ASSIGNED")).isEmpty();
        assertThat(stateMachine.validate("OPEN", "CLOSED")).isPresent();
        assertThat(stateMachine.validate("open", "ASSIGNED")).isPresent();
        assertThat(stateMachine.validate("OPEN", "MAGIC")).isPresent();
    }

    @Test
    void allowedTargetsAreExposedForUiHints() {
        assertThat(stateMachine.allowedTargets(IncidentStatus.ASSIGNED))
                .containsExactlyInAnyOrder(IncidentStatus.OPEN, IncidentStatus.IN_PROGRESS);
        assertThat(stateMachine.allowedTargets(null)).isEmpty();
    }
}
