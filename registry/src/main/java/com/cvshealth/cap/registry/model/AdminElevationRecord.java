// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.model;

import io.leangen.graphql.annotations.GraphQLNonNull;
import io.leangen.graphql.annotations.GraphQLQuery;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Admin-facing view of an elevation row, returned by {@code searchAdminElevations}. Unlike {@link AdminElevation}
 * (the caller's own session) it says who was elevated and whether the elevation was ended early. The member fields
 * are copies taken at request time, so they survive the member being offboarded.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AdminElevationRecord {

    @GraphQLNonNull
    private Long id;
    @GraphQLNonNull
    private Long memberId;
    @GraphQLNonNull
    private String memberExternalId;
    private String memberEmail;
    private String memberName;
    @GraphQLNonNull
    private String reason;
    @GraphQLNonNull
    private Instant startTs;
    @GraphQLNonNull
    private Instant endTs;
    @GraphQLQuery(description = "When the elevation was ended before endTs, or null if it ran to expiry (or is still active).")
    private Instant endedEarlyTs;
}
