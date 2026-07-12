package com.scheduler.security;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Principal object attached to SecurityContext after JWT auth.
 * We deliberately keep it thin (id + username + role) — no password, no full
 * user entity in memory per request.
 */
@Getter
@AllArgsConstructor
public class AuthenticatedUser {
    private final Long id;
    private final String username;
    private final String role;
}
