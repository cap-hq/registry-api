// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.Map;

/**
 * Installs a {@link JwtAuthenticationToken} in the {@link SecurityContextHolder} for unit tests.
 * Callers are responsible for clearing the context (typically in {@code @AfterEach}).
 */
final class TestJwts {

    private static final Map<String, Object> HEADERS = Map.of("header1", "value1");

    private TestJwts() {
    }

    /** Sets a JWT carrying exactly the given claims. */
    static void setJwt(Map<String, Object> claims) {
        Jwt jwt = new Jwt("some-token", Instant.now(), Instant.now().plusSeconds(60), HEADERS, claims);
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    /** Sets a machine-client JWT whose {@code clientId} and {@code clientName} claims are both {@code clientId}. */
    static void setNonUserJwt(String clientId) {
        setJwt(Map.of("clientId", clientId, "clientName", clientId));
    }

    /** Sets a human-user JWT with the given {@code externalId} claim. */
    static void setUserJwt(String externalId) {
        setJwt(Map.of("externalId", externalId));
    }
}
