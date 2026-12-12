package com.opssphere.security;

import java.util.Set;

/**
 * Authenticated identity carried in JWT claims and used across auth services.
 */
public record UserPrincipal(
        long id,
        String email,
        String firstName,
        String lastName,
        boolean enabled,
        Set<String> roles) {

    public String fullName() {
        return firstName + " " + lastName;
    }

    public static UserPrincipal from(com.opssphere.user.User user) {
        Set<String> roles = user.getRoles().stream().map(r -> r.getName()).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new UserPrincipal(
                user.getId(),
                user.getEmail(),
                user.getFirstName(),
                user.getLastName(),
                user.isEnabled(),
                roles);
    }
}
