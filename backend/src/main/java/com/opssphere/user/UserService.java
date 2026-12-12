package com.opssphere.user;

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

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository, RoleRepository roleRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public UserResponse create(CreateUserRequest request) {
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
        return toResponse(userRepository.save(user));
    }

    @Transactional(readOnly = true)
    public Page<UserResponse> list(String search, Pageable pageable) {
        Page<User> page = (search == null || search.isBlank())
                ? userRepository.findAll(pageable)
                : userRepository.findByEmailContainingIgnoreCase(search.trim(), pageable);
        return page.map(this::toResponse);
    }

    @Transactional
    public UserResponse setEnabled(long id, UpdateEnabledRequest request) {
        User user = find(id);
        boolean enable = request.enabled();
        if (!enable && user.isEnabled() && user.hasRole("ADMIN") && userRepository.countEnabledAdmins() <= 1) {
            throw ApiException.conflict("LAST_ADMIN",
                    "Cannot deactivate the last enabled administrator");
        }
        user.setEnabled(enable);
        return toResponse(userRepository.save(user));
    }

    @Transactional
    public UserResponse setRoles(long id, UpdateRolesRequest request) {
        User user = find(id);
        Set<Role> newRoles = resolveRoles(request.roles());
        boolean removingAdmin = user.hasRole("ADMIN")
                && newRoles.stream().noneMatch(r -> r.getName().equals("ADMIN"));
        if (user.isEnabled() && removingAdmin && userRepository.countEnabledAdmins() <= 1) {
            throw ApiException.conflict("LAST_ADMIN",
                    "Cannot remove the ADMIN role from the last enabled administrator");
        }
        user.getRoles().clear();
        user.getRoles().addAll(newRoles);
        return toResponse(userRepository.save(user));
    }

    private User find(long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("User not found"));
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
