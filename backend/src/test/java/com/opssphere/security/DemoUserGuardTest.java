package com.opssphere.security;

import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Demo accounts must be disabled automatically in production (REQUIREMENTS §4.1).
 */
@ExtendWith(MockitoExtension.class)
class DemoUserGuardTest {

    @Mock
    private UserRepository userRepository;

    @Test
    void disablesEnabledDemoUsersWhenProdProfileIsActive() {
        User demo = new User("admin@opssphere.local", "hash", "Demo", "Admin", true);
        when(userRepository.findEnabledByEmailDomain(DemoUserGuard.DEMO_EMAIL_DOMAIN))
                .thenReturn(List.of(demo));

        new DemoUserGuard(userRepository, true, "prod").run(null);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Iterable<User>> captor =
                org.mockito.ArgumentCaptor.forClass((Class) Iterable.class);
        verify(userRepository).saveAll(captor.capture());
        List<User> saved = new java.util.ArrayList<>();
        captor.getValue().forEach(saved::add);
        assertEquals(1, saved.size());
        assertFalse(saved.get(0).isEnabled(), "demo user must be disabled in prod");
    }

    @Test
    void doesNothingWhenFlagDisabled() {
        new DemoUserGuard(userRepository, false, "prod").run(null);
        verify(userRepository, never()).findEnabledByEmailDomain(anyString());
    }

    @Test
    void doesNothingOutsideProdProfile() {
        new DemoUserGuard(userRepository, true, "").run(null);
        new DemoUserGuard(userRepository, true, "dev,local").run(null);
        verify(userRepository, never()).findEnabledByEmailDomain(anyString());
        verify(userRepository, never()).saveAll(any());
    }
}
