// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.graphql;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

/**
 * Integration tests for the {@code isAdmin} GraphQL query.
 *
 * <p>The test profile sets {@code app.admin.authorized-teams: Personal-OneTester}.
 * {@code MEMBER1_EXTERNAL_ID} owns the {@code Personal-OneTester} team (created automatically
 * by {@link GraphQLTests#setUpBeforeEachTest()}), so calling {@code isAdmin} as MEMBER1
 * returns {@code true}.  MEMBER2 owns {@code Personal-TwoTester}, which is not in the list,
 * so their {@code isAdmin} returns {@code false}.
 */
public class AdminResolverIntegrationTests extends GraphQLTests {

    @Override
    @BeforeEach
    protected void setUpBeforeEachTest() {
        super.setUpBeforeEachTest();
    }

    @Override
    @AfterEach
    protected void setUpAfterEachTest() {
        super.setUpAfterEachTest();
    }

    @Test
    public void isAdmin_returnsTrue_forAdminTeamOwner() {
        // MEMBER1 owns Personal-OneTester which is in the authorized-teams list
        GraphQLQuery query = new GraphQLQuery("query { isAdmin }");

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.isAdmin", is(true));
    }

    @Test
    public void isAdmin_returnsFalse_forNonAdminUser() {
        // MEMBER2 owns Personal-TwoTester which is NOT in the authorized-teams list
        GraphQLQuery query = new GraphQLQuery("query { isAdmin }");

        givenGraphQL(query, MEMBER2_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.isAdmin", is(false));
    }

    @Test
    public void isAdmin_returnsFalse_forNonUserMachineClient() {
        // An ordinary machine client (X-Auth-Client-Id header) is not on an admin team, so it is not an admin
        GraphQLQuery query = new GraphQLQuery("query { isAdmin }");

        givenGraphQLNonUserClient(query, "some-machine-client")
                .body("errors", nullValue())
                .body("data.isAdmin", is(false));
    }

    @Test
    public void isAdmin_requires_authentication() {
        GraphQLQuery query = new GraphQLQuery("query { isAdmin }");

        givenGraphQLNoAuthThen401(query);
    }
}
