// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.model;

import io.leangen.graphql.annotations.GraphQLNonNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.io.Serializable;
import java.util.Set;

@AllArgsConstructor
@NoArgsConstructor
@Data
@SuperBuilder
public class TeamRequest implements Serializable {
    @GraphQLNonNull
    private String name;
    @GraphQLNonNull
    private TeamType type;
    private String description;
    private String emailList;
    private String slackChannel;
    private Set<String> pagingChannels;
}
