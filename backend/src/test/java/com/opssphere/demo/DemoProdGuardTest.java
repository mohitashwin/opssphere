package com.opssphere.demo;

import com.opssphere.audit.AuditService;
import com.opssphere.incident.IncidentRepository;
import com.opssphere.sla.SlaBreachRepository;
import com.opssphere.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Phase 7 production guard: even when opssphere.demo-data.enabled=true the
 * runner must do nothing once opssphere.env=production.
 */
class DemoProdGuardTest {

    private DemoDataRunner runner(String environment, TransactionTemplate tx) {
        return new DemoDataRunner(
                mock(IncidentRepository.class),
                mock(com.opssphere.incident.CategoryRepository.class),
                mock(com.opssphere.incident.SlaPolicyRepository.class),
                mock(UserRepository.class),
                mock(com.opssphere.incident.CommentRepository.class),
                mock(com.opssphere.incident.IncidentHistoryRepository.class),
                mock(SlaBreachRepository.class),
                mock(AuditService.class),
                tx,
                environment);
    }

    @Test
    void productionEnvironmentBlocksTheDatasetEvenWhenTheFlagIsOn() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        DemoDataRunner productionRunner = runner("production", tx);

        productionRunner.run(null);

        verifyNoInteractions(tx);
    }

    @Test
    void developmentEnvironmentProceeds() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(invocation -> 0);
        DemoDataRunner devRunner = runner("development", tx);

        devRunner.run(null);

        verify(tx).execute(any());
    }

    @Test
    void productionCheckIsCaseInsensitive() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        DemoDataRunner productionRunner = runner("Production", tx);

        productionRunner.run(null);

        verifyNoInteractions(tx);
    }
}
