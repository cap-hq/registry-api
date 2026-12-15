// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import com.cvshealth.cap.registry.model.ModelPair;
import com.cvshealth.cap.registry.model.TeamMemberRole;
import com.cvshealth.cap.registry.model.TeamView;
import com.cvshealth.cap.registry.model.TeamViewAuthClient;
import com.cvshealth.cap.registry.persistent.base.SecurityHelper;
import com.cvshealth.cap.registry.service.RegistryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Checks whether the current caller is an admin: an OWNER or MEMBER of a team in
 * {@code app.admin.authorized-teams}. Never throws; returns {@code false} for any
 * non-admin caller.
 *
 * <p>{@link CustomPermissionEvaluator} delegates its {@code validateAdminAuthorizedUser()}
 * to this service so that {@code AdminResolver} can expose the same check as a read-only
 * GraphQL query without coupling to the evaluator.
 */
@Service
@RequiredArgsConstructor
public class AdminAuthorizationService {

    private static final Set<TeamMemberRole> ADMIN_ROLES = EnumSet.of(TeamMemberRole.OWNER, TeamMemberRole.MEMBER);

    private final RegistryService registryService;

    /**
     * Returns {@code true} iff the current caller would pass {@code hasPermission(null, 'AdminTask', 'run')}:
     * the caller is on the environment-wide {@code authorized-teams} allowlist AND is an admin.
     * This is what the {@code isAdmin} GraphQL query reports.
     */
    public boolean canCurrentCallerRunAdminTasks() {
        return isCurrentCallerInAuthorizedTeams() && isCurrentCallerAdmin();
    }

    /**
     * Environment-wide allowlist ({@code authorized-teams}) checked before every string permission.
     * An empty list allows everyone. Users match on team membership (any role); machine clients
     * match on a team's auth client id or name.
     */
    public boolean isCurrentCallerInAuthorizedTeams() {
        List<TeamView> teams = registryService.getAuthorizedTeams();
        if (teams.isEmpty()) {
            return true;
        }
        return SecurityHelper.isNonUserJwt() ? isClientOnAnyTeam(teams) : isUserOnAnyTeam(teams);
    }

    /**
     * Returns {@code true} iff the caller's externalId (or clientId, for machine clients) matches
     * an OWNER or MEMBER of at least one team in {@code app.admin.authorized-teams}. This is the
     * exact rule {@code AdminTask}/{@code run} has always enforced.
     *
     * <p>Returns {@code false}, never throws, for anyone else. Members with a {@code null}
     * externalId are skipped.
     */
    public boolean isCurrentCallerAdmin() {
        String callerId = SecurityHelper.getCurrentUserExternalIdOrClientId();
        return flatten(registryService.getAdminAuthorizedTeams(), TeamView::getMembers)
                .anyMatch(m -> callerId.equalsIgnoreCase(m.getExternalId()) && ADMIN_ROLES.contains(m.getRole()));
    }

    private boolean isUserOnAnyTeam(List<TeamView> teams) {
        String callerId = SecurityHelper.getCurrentUserExternalIdOrClientId();
        return flatten(teams, TeamView::getMembers)
                .anyMatch(m -> callerId.equalsIgnoreCase(m.getExternalId()));
    }

    private boolean isClientOnAnyTeam(List<TeamView> teams) {
        ModelPair<String, String> idAndName = SecurityHelper.getAuthClientIdAndName();
        if (idAndName == null) {
            return false;
        }
        return flatten(teams, TeamView::getAuthClients)
                .map(TeamViewAuthClient::getClientId)
                .filter(Objects::nonNull)
                .anyMatch(id -> id.equalsIgnoreCase(idAndName.getFirst()) || id.equalsIgnoreCase(idAndName.getSecond()));
    }

    private static <T> Stream<T> flatten(List<TeamView> teams, Function<TeamView, List<T>> extractor) {
        return teams.stream().map(extractor).filter(Objects::nonNull).flatMap(List::stream);
    }
}
