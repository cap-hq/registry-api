// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.model;

import io.leangen.graphql.annotations.GraphQLNonNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** GraphQL output type for an admin elevation session (see {@code AdminElevationResolver}). */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AdminElevation {

    @GraphQLNonNull
    private Long id;
    @GraphQLNonNull
    private String reason;
    @GraphQLNonNull
    private Instant startTs;
    @GraphQLNonNull
    private Instant endTs;
}
