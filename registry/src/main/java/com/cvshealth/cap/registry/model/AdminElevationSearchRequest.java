// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.model;

import io.leangen.graphql.annotations.GraphQLInputField;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Filters for {@code searchAdminElevations}. Every field is optional and they combine with AND. For a single
 * day, pass that day's start as {@code startedFrom} and the next day's start as {@code startedTo}.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AdminElevationSearchRequest {

    @GraphQLInputField(description = "Exact externalId (Azure AD oid) of the admin who requested the elevation.")
    private String memberExternalId;

    @GraphQLInputField(description = "Only elevations whose startTs is at or after this instant (inclusive).")
    private Instant startedFrom;

    @GraphQLInputField(description = "Only elevations whose startTs is before this instant (exclusive).")
    private Instant startedTo;
}
