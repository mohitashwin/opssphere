package com.opssphere.user;

import com.opssphere.common.exception.ApiException;
import com.opssphere.user.dto.UpdateEnabledRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 7: the last-admin guard must hold under concurrency. Two enabled
 * administrators are demoted simultaneously; without serialization both
 * checks would pass and the system could end with zero enabled admins.
 */
@SpringBootTest
class LastAdminConcurrencyTest {

    @Autowired
    private UserService userService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private final List<String> tempEmails = new ArrayList<>();
    private final List<Long> disabledOriginalAdminIds = new ArrayList<>();
    private List<Long> tempAdminIds = List.of();
    private long actorId;

    @BeforeEach
    void setUp() {
        // Arrange exactly two enabled admins: two fresh temps, everyone else
        // temporarily disabled (restored in cleanup).
        actorId = userRepository.findByEmail("admin@opssphere.local").orElseThrow().getId();
        long adminA = createAdmin();
        long adminB = createAdmin();

        for (User user : userRepository.findAll()) {
            if (user.isEnabled() && user.hasRole("ADMIN")
                    && user.getId() != adminA && user.getId() != adminB) {
                userService.setEnabled(user.getId(), new UpdateEnabledRequest(false), actorId);
                disabledOriginalAdminIds.add(user.getId());
            }
        }
        assertThat(userRepository.countEnabledAdmins()).isEqualTo(2);
        tempAdminIds = List.of(adminA, adminB);
    }

    @AfterEach
    void cleanup() {
        for (Long id : disabledOriginalAdminIds) {
            if (userRepository.findById(id).map(u -> !u.isEnabled()).orElse(false)) {
                userService.setEnabled(id, new UpdateEnabledRequest(true), actorId);
            }
        }
        disabledOriginalAdminIds.clear();
        for (String email : tempEmails) {
            userRepository.findByEmail(email).ifPresent(userRepository::delete);
        }
        tempEmails.clear();
    }

    @Test
    void concurrentDemotionsNeverLeaveZeroEnabledAdmins() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger lastAdminErrors = new AtomicInteger();
        AtomicInteger successes = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (Long id : tempAdminIds) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        userService.setEnabled(id, new UpdateEnabledRequest(false), actorId);
                        successes.incrementAndGet();
                    } catch (ApiException e) {
                        if ("LAST_ADMIN".equals(e.getCode())) {
                            lastAdminErrors.incrementAndGet();
                        } else {
                            throw e;
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (java.util.concurrent.Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }

        // Invariant: at least one enabled administrator always remains.
        assertThat(userRepository.countEnabledAdmins()).isGreaterThanOrEqualTo(1);
        // With exactly two admins racing, exactly one wins and one is rejected.
        assertThat(successes.get()).isEqualTo(1);
        assertThat(lastAdminErrors.get()).isEqualTo(1);
    }

    private long createAdmin() {
        String email = "lastadmin-" + UUID.randomUUID() + "@test.local";
        tempEmails.add(email);
        User user = new User(email, passwordEncoder.encode("Passw0rd!234"),
                "Ada", "Admin", true);
        user.getRoles().add(roleRepository.findByName("ADMIN").orElseThrow());
        return userRepository.save(user).getId();
    }
}
