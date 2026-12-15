// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.graphql;

import com.cvshealth.cap.registry.security.AdminAuthorizationService;
import io.leangen.graphql.annotations.GraphQLNonNull;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.spqr.spring.annotations.GraphQLApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * GraphQL resolver exposing admin status as a read-only query, so the UI can show or hide the Admin tab
 * without making an admin-only request. Uses the same rule as {@code hasPermission(null, 'AdminTask', 'run')}.
 *
 * <p>Authentication is enforced by the security filter chain on every request to {@code /api/graphql}; no
 * {@code @PreAuthorize} is used because this query must return {@code false} (not an error) for anyone who
 * is not an admin.
 */
@Component
@GraphQLApi
@RequiredArgsConstructor
public class AdminResolver {

    private final AdminAuthorizationService adminAuthorizationService;

    @GraphQLQuery(name = "isAdmin",
            description = "true if the caller may run admin tasks: on the environment's authorized-teams allowlist "
                    + "and an OWNER or MEMBER of an admin team. Does not imply an active elevation; "
                    + "see activeAdminElevation.")
    public @GraphQLNonNull Boolean isAdmin() {
        return adminAuthorizationService.canCurrentCallerRunAdminTasks();
    }
}
