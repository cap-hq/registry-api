// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.Optional;

/**
 * Safe access to the request-scoped {@link ElevationContext}. On non-request threads (jobs, tests without a
 * request) there is no context, so {@link #current()} is empty and {@link #mark} does nothing.
 */
@Component
@RequiredArgsConstructor
public class ElevationContextAccessor {

    private final ObjectProvider<ElevationContext> provider;

    /** The context for the current request, or empty when no request scope is active. */
    public Optional<ElevationContext> current() {
        // @RequestScope beans are scoped proxies; the scope is usable whenever request attributes are bound
        return RequestContextHolder.getRequestAttributes() == null
                ? Optional.empty()
                : Optional.ofNullable(provider.getIfAvailable());
    }

    /** Records that the elevation granted the admin override on the given team (id or name) in this request. */
    public void mark(long elevationId, Object teamIdOrName) {
        current().ifPresent(ctx -> ctx.grant(elevationId, teamIdOrName));
    }
}
