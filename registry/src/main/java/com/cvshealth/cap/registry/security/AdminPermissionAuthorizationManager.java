// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import java.util.function.Supplier;

/**
 * Request-level equivalent of {@code @PreAuthorize("hasPermission(null, '<targetType>', '<permission>')")}.
 * <p>
 * Method security cannot be applied to Spring Boot actuator endpoints, so this lets a filter chain ask the same
 * {@link PermissionEvaluator} that guards {@code /api/v1/admin}. Anonymous callers are denied without
 * consulting the evaluator. The evaluator reports a non-admin by throwing {@code ApiException}, which a filter
 * would surface as a 500, so any failure inside it denies the request instead.
 */
@Slf4j
public final class AdminPermissionAuthorizationManager {

    private AdminPermissionAuthorizationManager() {
    }

    public static AuthorizationManager<RequestAuthorizationContext> of(
            Supplier<PermissionEvaluator> permissionEvaluator, String targetType, String permission) {
        return (authentication, context) -> {
            Authentication current = authentication.get();
            if (current == null || !current.isAuthenticated() || current instanceof AnonymousAuthenticationToken) {
                return new AuthorizationDecision(false);
            }
            try {
                return new AuthorizationDecision(
                        permissionEvaluator.get().hasPermission(current, null, targetType, permission));
            } catch (RuntimeException e) {
                // Class name only: exception messages carry the caller's identity.
                log.warn("Permission check {} {} failed with {}; denying", targetType, permission,
                        e.getClass().getSimpleName());
                return new AuthorizationDecision(false);
            }
        };
    }
}
