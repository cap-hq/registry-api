// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.model.audit;

import io.leangen.graphql.annotations.GraphQLQuery;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

@AllArgsConstructor
@NoArgsConstructor
@Data
@Builder
public class ChangeEventView implements Serializable {

    private Long eventId;
    private Integer version;
    private ChangeEventType eventType;
    private ChangeEventAction eventAction;
    private Long entityId;
    private ChangeEventStatus syncStatus;
    private ChangeEventDetails changes;
    private String createUser;
    private Instant createTimestamp;
    private String updateUser;
    private Instant updateTimestamp;
    /** Set when the change was made by an elevated admin; references {@code admin_elevation.id}. */
    @GraphQLQuery(description = "Set when the change was made by an elevated admin: the id of that admin elevation. Null otherwise.")
    private Long elevationId;
}
