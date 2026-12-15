package com.opssphere.user;

import com.opssphere.audit.AuditActions;
import com.opssphere.audit.AuditService;
import com.opssphere.audit.event.AuditEvent;
import com.opssphere.common.exception.ApiException;
import com.opssphere.user.dto.CreateUserRequest;
import com.opssphere.user.dto.UpdateEnabledRequest;
import com.opssphere.user.dto.UpdateRolesRequest;
import com.opssphere.user.dto.UserResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class UserService {

    /**
     * Advisory lock key serializing last-admin checks (Phase 7): two
     * concurrent demotions of different admins would otherwise both pass the
     * count&lt;=1 check and leave zero enabled administrators.
     */
    private static final long LAST_ADMIN_LOCK_KEY = 0x0_5053_5048L; // "SPSH"

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    public UserService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            PasswordEncoder passwordEncoder,
            AuditService auditService,
            org.springframework.jdbc.core.JdbcTemplate jdbcTemplate) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public UserResponse create(CreateUserRequest request, long actorId) {
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(email)) {
            throw ApiException.conflict("DUPLICATE_EMAIL", "A user with this email already exists");
        }
        Set<Role> roles = resolveRoles(request.roles());
        User user = new User(
                email,
                passwordEncoder.encode(request.password()),
                request.firstName().trim(),
                request.lastName().trim(),
                true);
        user.getRoles().addAll(roles);
        User saved = userRepository.save(user);
        auditService.record(new AuditEvent(
                actorId, AuditActions.USER_CREATED, "USER", saved.getId(),
                "Created user " + email + " with roles " + request.roles(), null));
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public Page<UserResponse> list(String search, Pageable pageable) {
        Page<User> page = (search == null || search.isBlank())
                ? userRepository.findAll(pageable)
                : userRepository.findByEmailContainingIgnoreCase(search.trim(), pageable);
        return page.map(this::toResponse);
    }

    @Transactional
    public UserResponse setEnabled(long id, UpdateEnabledRequest request, long actorId) {
        User user = find(id);
        boolean enable = request.enabled();
        if (!enable && user.isEnabled() && user.hasRole("ADMIN")) {
            lockLastAdminCheck();
            if (userRepository.countEnabledAdmins() <= 1) {
                throw ApiException.conflict("LAST_ADMIN",
                        "Cannot deactivate the last enabled administrator");
            }
        }
        user.setEnabled(enable);
        User saved = userRepository.save(user);
        auditService.record(new AuditEvent(
                actorId,
                enable ? AuditActions.USER_ENABLED : AuditActions.USER_DISABLED,
                "USER", saved.getId(),
                (enable ? "Enabled" : "Disabled") + " user " + saved.getEmail(), null));
        return toResponse(saved);
    }

    @Transactional
    public UserResponse setRoles(long id, UpdateRolesRequest request, long actorId) {
        User user = find(id);
        Set<String> oldRoles = user.getRoles().stream().map(Role::getName).collect(Collectors.toSet());
        Set<Role> newRoles = resolveRoles(request.roles());
        boolean removingAdmin = user.hasRole("ADMIN")
                && newRoles.stream().noneMatch(r -> r.getName().equals("ADMIN"));
        if (user.isEnabled() && removingAdmin) {
            lockLastAdminCheck();
            if (userRepository.countEnabledAdmins() <= 1) {
                throw ApiException.conflict("LAST_ADMIN",
                        "Cannot remove the ADMIN role from the last enabled administrator");
            }
        }
        user.getRoles().clear();
        user.getRoles().addAll(newRoles);
        User saved = userRepository.save(user);
        Set<String> newRoleNames = saved.getRoles().stream().map(Role::getName).collect(Collectors.toSet());
        auditService.record(new AuditEvent(
                actorId, AuditActions.USER_ROLES_CHANGED, "USER", saved.getId(),
                "Roles of " + saved.getEmail() + ": " + oldRoles + " -> " + newRoleNames, null));
        return toResponse(saved);
    }

    private User find(long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    /**
     * Transaction-scoped advisory lock held until commit/rollback; all
     * last-admin checks run while holding it, so they serialize globally
     * (single PostgreSQL node — no extra infrastructure).
     */
    private void lockLastAdminCheck() {
        jdbcTemplate.queryForObject(
                "SELECT 1 FROM (SELECT pg_advisory_xact_lock(?)) locked",
                Integer.class, LAST_ADMIN_LOCK_KEY);
    }

    private Set<Role> resolveRoles(List<String> roleNames) {
        List<String> normalized = roleNames.stream()
                .map(n -> n.trim().toUpperCase(Locale.ROOT))
                .distinct()
                .toList();
        Set<Role> roles = new LinkedHashSet<>(roleRepository.findByNameIn(normalized));
        if (roles.size() != normalized.size()) {
            Set<String> known = roles.stream().map(Role::getName).collect(Collectors.toSet());
            String unknown = normalized.stream().filter(n -> !known.contains(n)).findFirst().orElse("?");
            throw ApiException.badRequest("INVALID_ROLE", "Unknown role: " + unknown);
        }
        return roles;
    }

    private UserResponse toResponse(User user) {
        return new UserResponse(
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.isEnabled(),
                user.getRoles().stream().map(Role::getName).collect(Collectors.toUnmodifiableSet()),
                user.getLastLoginAt(),
                user.getCreatedAt());
    }
}
