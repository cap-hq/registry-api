// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.graphql;

import com.cvshealth.cap.registry.config.AdminElevationConfig;
import com.cvshealth.cap.registry.model.AdminElevation;
import com.cvshealth.cap.registry.model.AdminElevationSearchRequest;
import com.cvshealth.cap.registry.model.PaginatedAdminElevationResponse;
import com.cvshealth.cap.registry.model.PaginationInput;
import com.cvshealth.cap.registry.service.AdminElevationService;
import io.leangen.graphql.annotations.GraphQLNonNull;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLMutation;
import io.leangen.graphql.spqr.spring.annotations.GraphQLApi;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;

/** GraphQL operations for the admin-elevation lifecycle; the rules live in {@link AdminElevationService}. */
@Component
@GraphQLApi
@RequiredArgsConstructor
public class AdminElevationResolver {

    private final AdminElevationService adminElevationService;
    private final AdminElevationConfig adminElevationConfig;

    @GraphQLMutation(name = "requestAdminElevation",
            description = "Request a time-boxed admin elevation with a mandatory reason. "
                    + "If one is already active it is returned unchanged: the new reason is not recorded "
                    + "and the window is not extended.")
    public AdminElevation requestAdminElevation(@GraphQLNonNull String reason) {
        return adminElevationService.requestElevation(reason);
    }

    @GraphQLQuery(name = "activeAdminElevation",
            description = "Returns the caller's current active admin elevation, or null if none.")
    public AdminElevation activeAdminElevation() {
        return adminElevationService.getActiveElevation().orElse(null);
    }

    @GraphQLQuery(name = "adminElevationDurationMinutes",
            description = "How long a new admin elevation stays active, in minutes "
                    + "(app.admin.elevation.duration-minutes).")
    public @GraphQLNonNull Integer adminElevationDurationMinutes() {
        return adminElevationConfig.getDurationMinutes();
    }

    @GraphQLMutation(name = "endAdminElevation",
            description = "Ends the caller's active admin elevation before its natural expiry. "
                    + "Returns false when nothing was active (or the caller is a machine client).")
    public @GraphQLNonNull Boolean endAdminElevation() {
        return adminElevationService.endElevation();
    }

    @GraphQLQuery(name = "searchAdminElevations",
            description = "Admin audit search over all admin elevations, newest first (Registry Admin permission "
                    + "required; no active elevation needed). Filter by the elevated admin's externalId and/or a "
                    + "startTs range [startedFrom, startedTo); omit the request to list every elevation.")
    @PreAuthorize("hasPermission(null, 'AdminTask', 'run')")
    public @GraphQLNonNull PaginatedAdminElevationResponse searchAdminElevations(
            @GraphQLNonNull @Valid PaginationInput paginationInput, AdminElevationSearchRequest request) {
        return adminElevationService.searchElevations(paginationInput, request);
    }
}
