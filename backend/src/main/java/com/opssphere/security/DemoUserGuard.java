package com.opssphere.security;

import com.opssphere.user.User;
import com.opssphere.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Disables seeded demo accounts when running with the prod profile so they
 * can never be used (or accidentally left enabled) in production.
 */
@Component
public class DemoUserGuard implements ApplicationRunner {

    static final String DEMO_EMAIL_DOMAIN = "@opssphere.local";

    private static final Logger log = LoggerFactory.getLogger(DemoUserGuard.class);

    private final UserRepository userRepository;
    private final boolean disableInProd;
    private final String activeProfiles;

    public DemoUserGuard(
            UserRepository userRepository,
            @Value("${opssphere.security.demo-users.disable-in-prod:true}") boolean disableInProd,
            @Value("${spring.profiles.active:}") String activeProfiles) {
        this.userRepository = userRepository;
        this.disableInProd = disableInProd;
        this.activeProfiles = activeProfiles;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!disableInProd || activeProfiles == null || !activeProfiles.contains("prod")) {
            return;
        }
        List<User> demoUsers = userRepository.findEnabledByEmailDomain(DEMO_EMAIL_DOMAIN);
        if (demoUsers.isEmpty()) {
            return;
        }
        demoUsers.forEach(u -> u.setEnabled(false));
        userRepository.saveAll(demoUsers);
        log.warn("Disabled {} demo account(s) because the 'prod' profile is active", demoUsers.size());
    }
}
