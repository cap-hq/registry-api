// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.graphql;

import com.cvshealth.cap.registry.model.TeamMemberRole;
import com.cvshealth.cap.registry.model.TeamType;
import com.cvshealth.cap.registry.model.exception.ExceptionReason;
import com.cvshealth.cap.registry.persistent.MemberEntity;
import com.cvshealth.cap.registry.persistent.TeamMemberEntity;
import com.cvshealth.cap.registry.persistent.TeamMemberId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;

/**
 * Integration tests for the admin override on team member mutations.
 *
 * <p>The test profile sets {@code app.admin.authorized-teams: Personal-OneTester}.
 * {@code MEMBER1_EXTERNAL_ID} owns {@code Personal-OneTester}, so MEMBER1 is an admin.
 * MEMBER2 owns {@code Personal-TwoTester}, which is NOT in the list, so MEMBER2 is not an admin.
 *
 * <p>All tests use a shared team that MEMBER1 is NOT an OWNER of, so any successful operation
 * by MEMBER1 on that team must be granted by the admin override, not by team ownership.
 *
 * <p>Since the admin override now requires an active elevation, each test that exercises the
 * override first requests one for MEMBER1 via the {@code requestAdminElevation} mutation.
 */
public class TeamMemberAdminIntegrationTests extends GraphQLTests {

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

    /** Requests a 30-minute elevation for the given user via the GraphQL mutation. */
    private void requestElevationFor(String externalId) {
        GraphQLQuery elevate = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"integration test\") { id startTs endTs } }");
        givenGraphQL(elevate, externalId)
                .body("errors", org.hamcrest.Matchers.nullValue())
                .body("data.requestAdminElevation.id", org.hamcrest.Matchers.notNullValue());
    }

    // -------------------------------------------------------------------------
    // Helper methods
    // -------------------------------------------------------------------------

    /**
     * Saves a raw member entity to the DB.  The externalId must be unique per test; using
     * {@link #uniqueName} prevents collisions when tests run sequentially with shared Postgres.
     */
    private MemberEntity saveRawMember(String externalIdBase) {
        String externalId = uniqueName(externalIdBase);
        return memberRepository.save(MemberEntity.builder()
                .externalId(externalId)
                .externalAlias(externalId.toLowerCase().replaceAll("[^a-z0-9]", ""))
                .email(externalId + "@test.local")
                .name(externalId)
                .build());
    }

    private void addToTeam(Long teamId, Long memberId, TeamMemberRole role) {
        teamMemberRepository.save(TeamMemberEntity.builder()
                .id(TeamMemberId.builder().teamId(teamId).memberId(memberId).build())
                .role(role)
                .build());
    }

    private boolean isOnTeam(Long teamId, Long memberId) {
        return teamMemberRepository.findById(
                TeamMemberId.builder().teamId(teamId).memberId(memberId).build()).isPresent();
    }

    // -------------------------------------------------------------------------
    // Admin can create a team member on a team they are not part of
    // -------------------------------------------------------------------------

    @Test
    public void adminUser_canCreateTeamMemberByExternalId_onTeamTheyAreNotPartOf() {
        // MEMBER2 owns this team; MEMBER1 (admin) is NOT on it
        var team = teamRepository.save(buildTeam("AdminCreate", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        // MEMBER1 must hold an active elevation before the admin override is granted
        requestElevationFor(MEMBER1_EXTERNAL_ID);

        // MEMBER1 (admin) adds themselves as a MEMBER — using the externalId path
        GraphQLQuery query = new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId teamId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER));

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.createTeamMemberByExternalId.memberId", is(member1.getId().intValue()))
                .body("data.createTeamMemberByExternalId.teamId", is(team.getId().intValue()));

        assertThat(isOnTeam(team.getId(), member1.getId())).isTrue();
    }

    // -------------------------------------------------------------------------
    // Admin can update a team member's role on a team they are not part of
    // -------------------------------------------------------------------------

    @Test
    public void adminUser_canUpdateTeamMemberByExternalId_onTeamTheyAreNotPartOf() {
        // MEMBER2 and an extra OWNER are on this team; MEMBER1 (admin) is NOT
        var team = teamRepository.save(buildTeam("AdminUpdate", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        // Need a second OWNER so MEMBER2 can be demoted without breaking the at-least-one-owner rule
        var extraOwner = saveRawMember("extra-owner-update");
        addToTeam(team.getId(), extraOwner.getId(), TeamMemberRole.OWNER);

        // MEMBER1 must hold an active elevation before the admin override is granted
        requestElevationFor(MEMBER1_EXTERNAL_ID);

        // MEMBER1 (admin, not on team) demotes MEMBER2 from OWNER to MEMBER
        GraphQLQuery query = new GraphQLQuery(String.format(
                "mutation { updateTeamMemberByExternalId(teamName: \"%s\", externalId: \"%s\", role: %s) { memberId teamId role } }",
                team.getName(), MEMBER2_EXTERNAL_ID, TeamMemberRole.MEMBER));

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.updateTeamMemberByExternalId.memberId", is(member2.getId().intValue()))
                .body("data.updateTeamMemberByExternalId.teamId", is(team.getId().intValue()));
    }

    // -------------------------------------------------------------------------
    // Admin can remove a member from a team they are not part of
    // -------------------------------------------------------------------------

    @Test
    public void adminUser_canDeleteTeamMemberByExternalId_onTeamTheyAreNotPartOf() {
        // MEMBER2 (OWNER) and a deletable member are on this team; MEMBER1 (admin) is NOT
        var team = teamRepository.save(buildTeam("AdminDelete", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        var deletableMember = saveRawMember("deletable-member");
        addToTeam(team.getId(), deletableMember.getId(), TeamMemberRole.MEMBER);

        // MEMBER1 must hold an active elevation before the admin override is granted
        requestElevationFor(MEMBER1_EXTERNAL_ID);

        // MEMBER1 (admin, not on team) removes the deletable member
        GraphQLQuery query = new GraphQLQuery(String.format(
                "mutation { deleteTeamMemberByExternalId(teamName: \"%s\", externalId: \"%s\") }",
                team.getName(), deletableMember.getExternalId()));

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.deleteTeamMemberByExternalId", is(true));

        assertThat(isOnTeam(team.getId(), deletableMember.getId())).isFalse();
    }

    // -------------------------------------------------------------------------
    // Non-admin non-owner is denied
    // -------------------------------------------------------------------------

    @Test
    public void nonAdminUser_cannotCreateTeamMemberByExternalId_whenNotTeamOwner() {
        // MEMBER1 (OWNER) and MEMBER2 (MEMBER) are on this team
        // MEMBER2 is NOT admin; they cannot create a new team member (only OWNERs or admins can)
        var team = teamRepository.save(buildTeam("NonAdminDenied", TeamType.SHARED));
        addToTeam(team.getId(), member1.getId(), TeamMemberRole.OWNER);
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.MEMBER);

        // MEMBER2 (MEMBER, not admin) tries to add themselves as a different role — denied
        GraphQLQuery query = new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId teamId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.VIEWER));

        givenGraphQL(query, MEMBER2_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.ACCESS_DENIED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }

    // -------------------------------------------------------------------------
    // Business rule: at-least-one-owner still applies to admins
    // -------------------------------------------------------------------------

    @Test
    public void adminUser_cannotRemoveSoleOwner_businessRuleStillApplies() {
        // MEMBER2 is the SOLE OWNER; MEMBER1 (admin) cannot remove them
        var team = teamRepository.save(buildTeam("AdminSoleOwner", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        // Elevation needed for the admin override check to reach the business-rule validation
        requestElevationFor(MEMBER1_EXTERNAL_ID);

        GraphQLQuery query = new GraphQLQuery(String.format(
                "mutation { deleteTeamMemberByExternalId(teamName: \"%s\", externalId: \"%s\") }",
                team.getName(), MEMBER2_EXTERNAL_ID));

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.TEAMMEMBER_ONE_OWNER_REQUIRED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.BAD_REQUEST.name()));

        // MEMBER2 is still on the team
        assertThat(isOnTeam(team.getId(), member2.getId())).isTrue();
    }

    @Test
    public void adminUser_cannotDemoteSoleOwner_businessRuleStillApplies() {
        // MEMBER2 is the SOLE OWNER; MEMBER1 (admin) cannot demote them to MEMBER
        var team = teamRepository.save(buildTeam("AdminDemoteSole", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        // Elevation needed for the admin override check to reach the business-rule validation
        requestElevationFor(MEMBER1_EXTERNAL_ID);

        GraphQLQuery query = new GraphQLQuery(String.format(
                "mutation { updateTeamMemberByExternalId(teamName: \"%s\", externalId: \"%s\", role: %s) { memberId teamId role } }",
                team.getName(), MEMBER2_EXTERNAL_ID, TeamMemberRole.MEMBER));

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.TEAMMEMBER_ONE_OWNER_REQUIRED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.BAD_REQUEST.name()));
    }

    // -------------------------------------------------------------------------
    // Machine client never gets the admin override
    // -------------------------------------------------------------------------

    @Test
    public void machineClient_cannotCreateTeamMemberByExternalId_noAdminOverride() {
        // Machine clients (non-user JWTs) must never receive the admin override
        var team = teamRepository.save(buildTeam("MachineClientDenied", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        GraphQLQuery query = new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId teamId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER));

        // X-Auth-Client-Id header → isNonUser = true → admin override never applied
        givenGraphQLNonUserClient(query, "admin-test-machine-client")
                .body("errors.extensions.reason", hasItem(ExceptionReason.ACCESS_DENIED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }
}
