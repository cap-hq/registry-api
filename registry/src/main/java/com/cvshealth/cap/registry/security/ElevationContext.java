// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Request-scoped bean that records, per team, which admin elevation granted the admin override during
 * the current HTTP request. It is populated through {@link ElevationContextAccessor#mark} when
 * {@link CustomPermissionEvaluator} grants the override, and read by
 * {@link com.cvshealth.cap.registry.service.audit.AuditServiceLogPublisher} to tag only the audit
 * entries that concern a team the override was actually granted on.
 *
 * <p>Only the elevation ID is kept; {@code admin_elevation.id} links to the reason and timing.
 *
 * <p>Access it through {@link ElevationContextAccessor}, which is safe on non-request threads.
 */
@Component
@RequestScope
public class ElevationContext {

    /** Team key ({@code id:<id>} or {@code name:<lower-case name>}) to the elevation that granted the override. */
    private final Map<String, Long> elevationIdByTeam = new HashMap<>();

    /** Records that {@code elevationId} granted the admin override on the team identified by id (number) or name; a {@code null} team is ignored. */
    public void grant(long elevationId, Object teamIdOrName) {
        if (teamIdOrName == null) {
            return; // nothing to scope the tag to
        }
        elevationIdByTeam.put(key(teamIdOrName), elevationId);
    }

    /** Returns the elevation that granted the override on the team with the given id and/or name, if any. */
    public Optional<Long> elevationIdForTeam(Object teamId, String teamName) {
        Long byId = teamId == null ? null : elevationIdByTeam.get(key(teamId));
        if (byId != null) {
            return Optional.of(byId);
        }
        return Optional.ofNullable(teamName == null ? null : elevationIdByTeam.get(key(teamName)));
    }

    private static String key(Object teamIdOrName) {
        if (teamIdOrName instanceof Number number) {
            return "id:" + number.longValue();
        }
        return "name:" + String.valueOf(teamIdOrName).toLowerCase(Locale.ROOT);
    }
}
