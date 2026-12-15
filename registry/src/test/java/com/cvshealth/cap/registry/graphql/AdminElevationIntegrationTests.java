// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.graphql;

import com.cvshealth.cap.registry.config.AdminElevationConfig;
import com.cvshealth.cap.registry.model.TeamMemberRole;
import com.cvshealth.cap.registry.model.TeamType;
import com.cvshealth.cap.registry.model.exception.ExceptionReason;
import com.cvshealth.cap.registry.persistent.AdminElevationEntity;
import com.cvshealth.cap.registry.persistent.MemberEntity;
import com.cvshealth.cap.registry.persistent.TeamMemberEntity;
import com.cvshealth.cap.registry.persistent.TeamMemberId;
import com.cvshealth.cap.registry.service.MemberOffboardingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.*;

/**
 * Integration tests for the admin-elevation GraphQL operations.
 *
 * <p>Test profile sets {@code app.admin.authorized-teams: Personal-OneTester}. MEMBER1 owns
 * {@code Personal-OneTester} and is therefore an admin.  MEMBER2 is not an admin.
 *
 * <p>AC1 — elevation persists + invalid inputs rejected.
 * AC2 — add member on non-owned team succeeds with elevated override; {@code audit_log.elevation_id} set.
 * AC3 — remove member on non-owned team succeeds with elevation; {@code audit_log.elevation_id} set.
 * AC4 — update member role on non-owned team succeeds with elevation; {@code audit_log.elevation_id} set.
 * AC5 — without elevation (or after expiry / early-end) the admin override is denied.
 */
public class AdminElevationIntegrationTests extends GraphQLTests {

    @Autowired
    private MemberOffboardingService memberOffboardingService;

    @Autowired
    private AdminElevationConfig adminElevationConfig;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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

    // -------------------------------------------------------------------------
    // Helper methods
    // -------------------------------------------------------------------------

    private MemberEntity saveRawMember(String externalIdBase) {
        String externalId = uniqueName(externalIdBase);
        return memberRepository.save(MemberEntity.builder()
                .externalId(externalId)
                .externalAlias(externalId.toLowerCase().replaceAll("[^a-z0-9]", ""))
                .email(externalId + "@test.local")
                .name(externalId)
                .build());
    }

    private void expireAllElevations() {
        jdbcTemplate.update("update admin_elevation set end_ts = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(1)));
    }

    private void addToTeam(Long teamId, Long memberId, TeamMemberRole role) {
        teamMemberRepository.save(TeamMemberEntity.builder()
                .id(TeamMemberId.builder().teamId(teamId).memberId(memberId).build())
                .role(role)
                .build());
    }

    // -------------------------------------------------------------------------
    // AC1 — requestAdminElevation: persists a row; re-request returns the same one
    // -------------------------------------------------------------------------

    @Test
    public void requestElevation_persists_elevation_row() {
        GraphQLQuery query = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"support ticket 123\") { id reason startTs endTs } }");

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.requestAdminElevation.id", notNullValue())
                .body("data.requestAdminElevation.reason", is("support ticket 123"))
                .body("data.requestAdminElevation.startTs", notNullValue())
                .body("data.requestAdminElevation.endTs", notNullValue());

        assertThat(adminElevationRepository.count()).isEqualTo(1L);
    }

    @Test
    public void requestElevation_reRequest_returns_same_elevation() {
        GraphQLQuery query = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"first request\") { id } }");

        // First request
        int firstId = givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .extract().path("data.requestAdminElevation.id");

        // Second request with different reason — should return the same elevation id
        GraphQLQuery query2 = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"second request\") { id } }");
        int secondId = givenGraphQL(query2, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .extract().path("data.requestAdminElevation.id");

        assertThat(firstId).isEqualTo(secondId);
        assertThat(adminElevationRepository.count()).isEqualTo(1L);
    }

    @Test
    public void requestElevation_blankReason_rejected() {
        GraphQLQuery query = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"   \") { id } }");

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", not(empty()))
                .body("errors.extensions.reason",
                        hasItem(ExceptionReason.ADMIN_ELEVATION_REASON_REQUIRED.toString()));
    }

    @Test
    public void requestElevation_tooLongReason_rejected() {
        String longReason = "x".repeat(201); // default app.admin.elevation.reason-max-length is 200
        GraphQLQuery query = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"" + longReason + "\") { id } }");

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", not(empty()))
                .body("errors.extensions.reason",
                        hasItem(ExceptionReason.ADMIN_ELEVATION_REASON_TOO_LONG.toString()));
    }

    @Test
    public void requestElevation_reasonAtMaxLength_accepted() {
        String reason = "x".repeat(200);
        GraphQLQuery query = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"" + reason + "\") { id } }");

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.requestAdminElevation.id", notNullValue());
    }

    @Test
    public void requestElevation_nonAdmin_rejected() {
        // MEMBER2 is not in app.admin.authorized-teams
        GraphQLQuery query = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"trying to elevate\") { id } }");

        givenGraphQL(query, MEMBER2_EXTERNAL_ID)
                .body("errors", not(empty()))
                .body("errors.extensions.reason",
                        hasItem(ExceptionReason.NOT_IN_ADMIN_AUTHORIZED_TEAMS_LIST.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }

    @Test
    public void requestElevation_machineClient_rejected() {
        GraphQLQuery query = new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"machine attempt\") { id } }");

        givenGraphQLNonUserClient(query, "some-svc-client")
                .body("errors", not(empty()))
                .body("errors.extensions.reason",
                        hasItem(ExceptionReason.ADMIN_ELEVATION_MACHINE_CLIENT_DENIED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }

    // -------------------------------------------------------------------------
    // activeAdminElevation query
    // -------------------------------------------------------------------------

    @Test
    public void activeAdminElevation_returnsNull_whenNoElevation() {
        GraphQLQuery query = new GraphQLQuery("query { activeAdminElevation { id } }");

        givenGraphQL(query, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.activeAdminElevation", nullValue());
    }

    @Test
    public void activeAdminElevation_returnsElevation_whenActive() {
        // Request first
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"active test\") { id } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        // Then query
        givenGraphQL(new GraphQLQuery("query { activeAdminElevation { id reason } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.activeAdminElevation.id", notNullValue())
                .body("data.activeAdminElevation.reason", is("active test"));
    }

    @Test
    public void adminElevationDurationMinutes_returnsConfiguredWindow() {
        givenGraphQL(new GraphQLQuery("query { adminElevationDurationMinutes }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.adminElevationDurationMinutes", is(adminElevationConfig.getDurationMinutes()));
    }

    @Test
    public void requestElevation_window_matchesConfiguredDuration() {
        var response = givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"window test\") { startTs endTs } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .extract();
        Instant start = Instant.parse(response.path("data.requestAdminElevation.startTs"));
        Instant end = Instant.parse(response.path("data.requestAdminElevation.endTs"));

        assertThat(Duration.between(start, end).toMinutes())
                .isEqualTo(adminElevationConfig.getDurationMinutes());
    }

    // -------------------------------------------------------------------------
    // AC2 — add member on non-owned team succeeds when elevated; elevation_id set
    // -------------------------------------------------------------------------

    @Test
    public void adminOverride_addMember_withElevation_succeeds_and_setsElevationId() {
        var team = teamRepository.save(buildTeam("ElevatedAdd", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        // Request elevation first
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"AC2 add\") { id } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        // Admin override add
        GraphQLQuery addQuery = new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId teamId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER));
        givenGraphQL(addQuery, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.createTeamMemberByExternalId.memberId", is(member1.getId().intValue()));

        // Verify audit_log.elevation_id was set
        assertThat(changeEventRepository.findAll())
                .anyMatch(e -> e.getElevationId() != null);
    }

    // -------------------------------------------------------------------------
    // AC3 — remove member on non-owned team succeeds when elevated; elevation_id set
    // -------------------------------------------------------------------------

    @Test
    public void adminOverride_removeMember_withElevation_succeeds_and_setsElevationId() {
        var team = teamRepository.save(buildTeam("ElevatedRemove", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        var target = saveRawMember("remove-target");
        addToTeam(team.getId(), target.getId(), TeamMemberRole.MEMBER);

        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"AC3 remove\") { id } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        GraphQLQuery removeQuery = new GraphQLQuery(String.format(
                "mutation { deleteTeamMemberByExternalId(teamName: \"%s\", externalId: \"%s\") }",
                team.getName(), target.getExternalId()));
        givenGraphQL(removeQuery, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.deleteTeamMemberByExternalId", is(true));

        assertThat(changeEventRepository.findAll())
                .anyMatch(e -> e.getElevationId() != null);
    }

    // -------------------------------------------------------------------------
    // AC4 — update member role on non-owned team succeeds when elevated; elevation_id set
    // -------------------------------------------------------------------------

    @Test
    public void adminOverride_updateMemberRole_withElevation_succeeds_and_setsElevationId() {
        var team = teamRepository.save(buildTeam("ElevatedUpdate", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        var extraOwner = saveRawMember("extra-owner-ac4");
        addToTeam(team.getId(), extraOwner.getId(), TeamMemberRole.OWNER);

        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"AC4 update\") { id } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        GraphQLQuery updateQuery = new GraphQLQuery(String.format(
                "mutation { updateTeamMemberByExternalId(teamName: \"%s\", externalId: \"%s\", role: %s) { memberId role } }",
                team.getName(), MEMBER2_EXTERNAL_ID, TeamMemberRole.MEMBER));
        givenGraphQL(updateQuery, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.updateTeamMemberByExternalId.memberId", is(member2.getId().intValue()));

        assertThat(changeEventRepository.findAll())
                .anyMatch(e -> e.getElevationId() != null);
    }

    // -------------------------------------------------------------------------
    // AC5 — without elevation the admin override is denied
    // -------------------------------------------------------------------------

    @Test
    public void adminOverride_withoutElevation_denied() {
        var team = teamRepository.save(buildTeam("NoElevation", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        // No elevation requested
        GraphQLQuery addQuery = new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId teamId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER));

        givenGraphQL(addQuery, MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.ACCESS_DENIED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }

    @Test
    public void adminOverride_expiredElevation_denied() {
        var team = teamRepository.save(buildTeam("ExpiredElevation", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        // Request elevation then immediately expire it via repository
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"will expire\") { id } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        // Expire the elevation by moving end_ts into the past. end_ts is updatable = false in JPA (an
        // elevation is never extended), so the test goes straight to the table.
        expireAllElevations();

        GraphQLQuery addQuery = new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId teamId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER));

        givenGraphQL(addQuery, MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.ACCESS_DENIED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }

    @Test
    public void elevationWindow_cannotBeExtendedThroughJpa() {
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"original reason\") { id } }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());
        AdminElevationEntity elevation = adminElevationRepository.findAll().get(0);
        Instant originalEnd = elevation.getEndTs();

        elevation.setEndTs(originalEnd.plusSeconds(3600));
        elevation.setReason("rewritten reason");
        adminElevationRepository.saveAndFlush(elevation);

        AdminElevationEntity reloaded = adminElevationRepository.findById(elevation.getId()).orElseThrow();
        assertThat(reloaded.getEndTs()).isCloseTo(originalEnd, within(1, java.time.temporal.ChronoUnit.MILLIS));
        assertThat(reloaded.getReason()).isEqualTo("original reason");
        assertThat(reloaded.toString()).doesNotContain("original reason").doesNotContain("@");
    }

    @Test
    public void adminOverride_endedEarlyElevation_denied() {
        var team = teamRepository.save(buildTeam("EndedElevation", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        // Request elevation then end it early
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"will end early\") { id } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        givenGraphQL(new GraphQLQuery("mutation { endAdminElevation }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.endAdminElevation", is(true));

        // Now try admin override — should be denied
        GraphQLQuery addQuery = new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId teamId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER));

        givenGraphQL(addQuery, MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.ACCESS_DENIED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }

    // -------------------------------------------------------------------------
    // Owner's own-team action is NOT marked elevated
    // -------------------------------------------------------------------------

    @Test
    public void ownerAction_onOwnedTeam_notMarkedElevated() {
        // MEMBER1 IS the owner of this team — override is never needed
        var team = teamRepository.save(buildTeam("OwnerTeam", TeamType.SHARED));
        addToTeam(team.getId(), member1.getId(), TeamMemberRole.OWNER);

        // Request elevation (it exists, but should not be used for own-team operations)
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"owner test\") { id } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        // MEMBER1 as OWNER adds MEMBER2
        GraphQLQuery addQuery = new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId } }",
                MEMBER2_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER));
        givenGraphQL(addQuery, MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        // No audit_log row should have elevation_id set (owner path skips override)
        assertThat(changeEventRepository.findAll())
                .noneMatch(e -> e.getElevationId() != null);
    }

    // -------------------------------------------------------------------------
    // Elevation does NOT apply to Application mutations (not team-member target)
    // -------------------------------------------------------------------------

    @Test
    public void elevation_notHonoredFor_applicationMutations() {
        // MEMBER2 owns this team and its apps; MEMBER1 is not on the team
        var team = teamRepository.save(buildTeam("AppMutationTeam", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);

        // Request elevation as MEMBER1
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"app test\") { id } }"),
                MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        // MEMBER1 tries to create an application on a team they don't own — should fail.
        // Uses teamName (the correct field on ApplicationRequest) so SPQR binds the input
        // properly and the permission check is what denies the request, not schema validation.
        GraphQLQuery appQuery = new GraphQLQuery(String.format(
                "mutation { createApplication(application: {name: \"testapp\", teamName: \"%s\", description: \"test\"}) { id } }",
                team.getName()));

        givenGraphQL(appQuery, MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.ACCESS_DENIED.toString()));
    }

    // -------------------------------------------------------------------------
    // endAdminElevation — requires active elevation
    // -------------------------------------------------------------------------

    @Test
    public void endAdminElevation_whenNoElevation_returnsFalse() {
        givenGraphQL(new GraphQLQuery("mutation { endAdminElevation }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.endAdminElevation", is(false));
    }

    // -------------------------------------------------------------------------
    // Machine clients and non-admins: guarded read/end endpoints
    // -------------------------------------------------------------------------

    @Test
    public void activeAdminElevation_machineClient_returnsNull() {
        givenGraphQLNonUserClient(new GraphQLQuery("query { activeAdminElevation { id } }"), "some-svc-client")
                .body("errors", nullValue())
                .body("data.activeAdminElevation", nullValue());
    }

    @Test
    public void endAdminElevation_machineClient_returnsFalse() {
        givenGraphQLNonUserClient(new GraphQLQuery("mutation { endAdminElevation }"), "some-svc-client")
                .body("errors", nullValue())
                .body("data.endAdminElevation", is(false));
    }

    @Test
    public void activeAndEndAdminElevation_nonAdmin_nullAndFalse() {
        givenGraphQL(new GraphQLQuery("query { activeAdminElevation { id } }"), MEMBER2_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.activeAdminElevation", nullValue());
        givenGraphQL(new GraphQLQuery("mutation { endAdminElevation }"), MEMBER2_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.endAdminElevation", is(false));
    }

    // -------------------------------------------------------------------------
    // Elevated actions are tagged: elevation_id and the performedAsAdmin context
    // -------------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    public void adminOverride_taggedChangeEvent_hasPerformedAsAdminContext_withoutReason() {
        var team = teamRepository.save(buildTeam("ElevatedContext", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"context check\") { id } }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        givenGraphQL(new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER)), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        var elevationId = adminElevationRepository.findAll().get(0).getId();
        var tagged = changeEventRepository.findAll().stream()
                .filter(e -> e.getElevationId() != null).toList();
        assertThat(tagged).isNotEmpty().allMatch(e -> elevationId.equals(e.getElevationId()));
        Map<String, Object> changes = (Map<String, Object>) tagged.get(0).getChanges();
        Map<String, Object> context = (Map<String, Object>) changes.get("context");
        assertThat(context).containsEntry("performedAsAdmin", true).doesNotContainKey("elevationReason");

        // An ordinary (non-elevated) change by the team OWNER is not tagged
        givenGraphQL(new GraphQLQuery(String.format(
                "mutation { updateTeamMemberByExternalId(teamName: \"%s\", externalId: \"%s\", role: %s) { memberId } }",
                team.getName(), MEMBER1_EXTERNAL_ID, TeamMemberRole.OWNER)), MEMBER2_EXTERNAL_ID)
                .body("errors", nullValue());
        var untagged = changeEventRepository.findAll().stream()
                .filter(e -> e.getElevationId() == null).toList();
        assertThat(untagged).isNotEmpty();

        // elevationId is readable through the API, not just persisted
        String eventsQuery = """
                query { getChangeEvents(paginationInput: { pageSize: 50, pageNumber: 1 },
                                        request: { clientId: "test-client", eventTypes: [TEAM_MEMBER] })
                        { changeEvents { eventId elevationId } } }
                """;
        String byId = "data.getChangeEvents.changeEvents.find { it.eventId == %d }.elevationId";
        givenGraphQL(new GraphQLQuery(eventsQuery), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body(String.format(byId, tagged.get(0).getId()), is(elevationId.intValue()))
                .body(String.format(byId, untagged.get(untagged.size() - 1).getId()), nullValue());
    }

    // -------------------------------------------------------------------------
    // Leave-team path (canRemoveTeamMemberByExternalAlias) under the admin override
    // -------------------------------------------------------------------------

    @Test
    public void adminOverride_removeMemberByExternalAlias_withElevation_succeeds_and_setsElevationId() {
        var team = teamRepository.save(buildTeam("ElevatedAliasRemove", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        var target = saveRawMember("alias-remove-target");
        addToTeam(team.getId(), target.getId(), TeamMemberRole.MEMBER);
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"alias remove\") { id } }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        givenGraphQL(new GraphQLQuery(String.format(
                "mutation { deleteTeamMemberByExternalAlias(teamName: \"%s\", externalAlias: \"%s\") }",
                team.getName(), target.getExternalAlias())), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.deleteTeamMemberByExternalAlias", is(true));

        assertThat(teamMemberRepository.findById(
                TeamMemberId.builder().teamId(team.getId()).memberId(target.getId()).build())).isEmpty();
        assertThat(changeEventRepository.findAll()).anyMatch(e -> e.getElevationId() != null);
    }

    @Test
    public void adminOverride_removeMemberByExternalAlias_withoutElevation_denied() {
        var team = teamRepository.save(buildTeam("NoElevationAliasRemove", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        var target = saveRawMember("alias-remove-denied");
        addToTeam(team.getId(), target.getId(), TeamMemberRole.MEMBER);

        givenGraphQL(new GraphQLQuery(String.format(
                "mutation { deleteTeamMemberByExternalAlias(teamName: \"%s\", externalAlias: \"%s\") }",
                team.getName(), target.getExternalAlias())), MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.ACCESS_DENIED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }

    // -------------------------------------------------------------------------
    // An admin who loses admin status while still elevated is denied
    // -------------------------------------------------------------------------

    @Test
    public void adminOverride_adminStatusLost_whileElevated_denied() {
        var team = teamRepository.save(buildTeam("LostAdmin", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"about to lose admin\") { id } }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        // MEMBER1 leaves the admin team (their personal team, listed in app.admin.authorized-teams)
        var adminTeam = teamRepository.findByName("Personal-OneTester").orElseThrow();
        teamMemberRepository.deleteById(
                TeamMemberId.builder().teamId(adminTeam.getId()).memberId(member1.getId()).build());

        // the elevation row is still active, but isCurrentCallerAdmin() runs first and fails
        assertThat(adminElevationRepository.findAll()).hasSize(1);
        givenGraphQL(new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER)), MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason", hasItem(ExceptionReason.ACCESS_DENIED.toString()))
                .body("errors.extensions.status", hasItem(HttpStatus.FORBIDDEN.name()));
    }

    // -------------------------------------------------------------------------
    // Concurrency: two simultaneous requests create one active elevation
    // -------------------------------------------------------------------------

    @Test
    public void requestElevation_concurrentRequests_createOnlyOneActiveElevation() throws Exception {
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Callable<Integer>> tasks = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int n = i;
                tasks.add(() -> {
                    ready.countDown();
                    go.await();
                    return givenGraphQL(new GraphQLQuery(
                            "mutation { requestAdminElevation(reason: \"concurrent " + n + "\") { id } }"),
                            MEMBER1_EXTERNAL_ID)
                            .body("errors", nullValue())
                            .extract().<Integer>path("data.requestAdminElevation.id");
                });
            }
            List<Future<Integer>> futures = tasks.stream().map(pool::submit).toList();
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            java.util.Set<Integer> ids = new java.util.HashSet<>();
            for (Future<Integer> f : futures) {
                ids.add(f.get(60, TimeUnit.SECONDS));
            }
            assertThat(ids).hasSize(1);
            assertThat(adminElevationRepository.count()).isEqualTo(1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void endElevation_concurrentCalls_endAndAuditOnlyOnce() throws Exception {
        givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"end race\") { id } }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Callable<Boolean>> tasks = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    ready.countDown();
                    go.await();
                    return givenGraphQL(new GraphQLQuery("mutation { endAdminElevation }"), MEMBER1_EXTERNAL_ID)
                            .body("errors", nullValue())
                            .extract().<Boolean>path("data.endAdminElevation");
                });
            }
            List<Future<Boolean>> futures = tasks.stream().map(pool::submit).toList();
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Boolean> results = new java.util.ArrayList<>();
            for (Future<Boolean> f : futures) {
                results.add(f.get(60, TimeUnit.SECONDS));
            }
            assertThat(results).containsOnlyOnce(true);
            assertThat(changeEventRepository.findAll())
                    .filteredOn(e -> "ADMIN_ELEVATION".equals(e.getEventType()))
                    .filteredOn(e -> "END_ELEVATION".equals(e.getAuditType()))
                    .hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // Elevation change events never carry the free-text reason or contact details
    // -------------------------------------------------------------------------

    @Test
    public void elevationChangeEvents_doNotCarryReasonOrContactDetails() {
        String secretReason = "secret-incident-INC0012345";
        givenGraphQL(new GraphQLQuery(String.format(
                "mutation { requestAdminElevation(reason: \"%s\") { id } }", secretReason)), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());
        givenGraphQL(new GraphQLQuery("mutation { endAdminElevation }"), MEMBER1_EXTERNAL_ID)
                .body("data.endAdminElevation", is(true));

        var elevation = adminElevationRepository.findAll().get(0);
        assertThat(elevation.getMemberEmail()).as("seeded member needs an email for this check").isNotBlank();
        var elevationEvents = changeEventRepository.findAll().stream()
                .filter(e -> "ADMIN_ELEVATION".equals(e.getEventType()))
                .toList();

        assertThat(elevationEvents).hasSize(2); // ELEVATE + END_ELEVATION
        assertThat(elevationEvents).allSatisfy(e -> {
            String changes = String.valueOf(e.getChanges());
            assertThat(changes)
                    .doesNotContain(secretReason)
                    .doesNotContain(elevation.getMemberEmail())
                    .doesNotContain("reason")
                    .doesNotContain("memberEmail")
                    .doesNotContain("memberName")
                    .contains(String.valueOf(elevation.getId()));
        });
    }

    // -------------------------------------------------------------------------
    // Offboarding a member who has an elevation row (no FK from admin_elevation to member)
    // -------------------------------------------------------------------------

    @Test
    public void offboardMember_withElevationRow_succeeds_andKeepsElevationForAudit() {
        var leaver = saveRawMember("offboard-elevated");
        var now = Instant.now();
        var elevation = adminElevationRepository.save(AdminElevationEntity.builder()
                .memberId(leaver.getId())
                .memberExternalId(leaver.getExternalId())
                .memberEmail(leaver.getEmail())
                .memberName(leaver.getExternalAlias())
                .reason("elevated before leaving")
                .startTs(now.minusSeconds(60))
                .endTs(now.plusSeconds(600))
                .build());

        boolean removed = memberOffboardingService.removeMemberFromRegistry(leaver.getId(), MEMBER1_EXTERNAL_ID);

        assertThat(removed).isTrue();
        assertThat(memberRepository.findById(leaver.getId())).isEmpty();
        var kept = adminElevationRepository.findById(elevation.getId()).orElseThrow();
        assertThat(kept.getMemberExternalId()).isEqualTo(leaver.getExternalId());
        assertThat(kept.getMemberEmail()).isEqualTo(leaver.getEmail());
    }

    // -------------------------------------------------------------------------
    // searchAdminElevations / getChangeEventsByElevationId (admin audit queries)
    // -------------------------------------------------------------------------

    private AdminElevationEntity saveElevation(MemberEntity member, Instant start) {
        return adminElevationRepository.save(AdminElevationEntity.builder()
                .memberId(member.getId())
                .memberExternalId(member.getExternalId())
                .memberEmail(member.getEmail())
                .memberName(member.getExternalAlias())
                .reason("seeded " + start)
                .startTs(start)
                .endTs(start.plus(Duration.ofMinutes(30)))
                .build());
    }

    private static final String SEARCH_FIELDS =
            "{ totalRecordCount adminElevations { id memberExternalId reason startTs endedEarlyTs } }";

    @Test
    public void searchAdminElevations_filtersByMemberAndHalfOpenStartRange_newestFirst() {
        var alice = saveRawMember("search-alice");
        var bob = saveRawMember("search-bob");
        Instant day = Instant.parse("2026-11-30T00:00:00Z");
        Instant nextDay = day.plus(Duration.ofDays(1));
        var aliceEarly = saveElevation(alice, day.plus(Duration.ofHours(1)));
        var aliceLate = saveElevation(alice, day.plus(Duration.ofHours(5)));
        saveElevation(alice, nextDay); // exactly at startedTo: excluded (exclusive upper bound)
        saveElevation(bob, day.plus(Duration.ofHours(2)));

        givenGraphQL(new GraphQLQuery(String.format("""
                query { searchAdminElevations(paginationInput: {pageNumber: 1, pageSize: 10},
                    request: {memberExternalId: "%s", startedFrom: "%s", startedTo: "%s"}) %s }
                """, alice.getExternalId(), day, nextDay, SEARCH_FIELDS)), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.searchAdminElevations.totalRecordCount", is(2))
                .body("data.searchAdminElevations.adminElevations.id",
                        contains(aliceLate.getId().intValue(), aliceEarly.getId().intValue()))
                .body("data.searchAdminElevations.adminElevations.memberExternalId",
                        everyItem(is(alice.getExternalId())));
    }

    @Test
    public void searchAdminElevations_withoutFilters_returnsAllIncludingEndedEarly() {
        givenGraphQL(new GraphQLQuery("mutation { requestAdminElevation(reason: \"audit me\") { id } }"),
                MEMBER1_EXTERNAL_ID).body("errors", nullValue());
        givenGraphQL(new GraphQLQuery("mutation { endAdminElevation }"), MEMBER1_EXTERNAL_ID)
                .body("data.endAdminElevation", is(true));

        givenGraphQL(new GraphQLQuery("query { searchAdminElevations(paginationInput: {pageNumber: 1, pageSize: 10}) "
                + SEARCH_FIELDS + " }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.searchAdminElevations.totalRecordCount", is(1))
                .body("data.searchAdminElevations.adminElevations[0].memberExternalId", is(MEMBER1_EXTERNAL_ID))
                .body("data.searchAdminElevations.adminElevations[0].reason", is("audit me"))
                .body("data.searchAdminElevations.adminElevations[0].endedEarlyTs", notNullValue());
    }

    @Test
    public void searchAdminElevations_invertedRange_rejected() {
        givenGraphQL(new GraphQLQuery("""
                query { searchAdminElevations(paginationInput: {pageNumber: 1, pageSize: 10},
                    request: {startedFrom: "2026-12-02T00:00:00Z", startedTo: "2026-12-01T00:00:00Z"})
                    { totalRecordCount } }
                """), MEMBER1_EXTERNAL_ID)
                .body("errors.extensions.reason",
                        hasItem(ExceptionReason.ADMIN_ELEVATION_SEARCH_INVALID_RANGE.toString()));
    }

    @Test
    public void searchAdminElevations_nonAdmin_denied() {
        givenGraphQL(new GraphQLQuery("query { searchAdminElevations(paginationInput: {pageNumber: 1, pageSize: 10}) "
                + SEARCH_FIELDS + " }"), MEMBER2_EXTERNAL_ID)
                .body("errors.extensions.reason",
                        hasItem(ExceptionReason.NOT_IN_ADMIN_AUTHORIZED_TEAMS_LIST.toString()))
                .body("data.searchAdminElevations", nullValue());
    }

    @Test
    public void getChangeEventsByElevationId_returnsOnlyThatElevationsEvents() {
        var team = teamRepository.save(buildTeam("ElevatedSearch", TeamType.SHARED));
        addToTeam(team.getId(), member2.getId(), TeamMemberRole.OWNER);
        int elevationId = givenGraphQL(new GraphQLQuery(
                "mutation { requestAdminElevation(reason: \"search events\") { id } }"), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .extract().path("data.requestAdminElevation.id");
        givenGraphQL(new GraphQLQuery(String.format(
                "mutation { createTeamMemberByExternalId(externalId: \"%s\", teamName: \"%s\", role: %s) { memberId } }",
                MEMBER1_EXTERNAL_ID, team.getName(), TeamMemberRole.MEMBER)), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue());

        long tagged = changeEventRepository.findAll().stream()
                .filter(e -> Long.valueOf(elevationId).equals(e.getElevationId())).count();
        assertThat(tagged).as("the admin override should tag at least one change event").isPositive();
        assertThat(changeEventRepository.findAll()).anyMatch(e -> e.getElevationId() == null);

        String query = String.format("""
                query { getChangeEventsByElevationId(paginationInput: {pageNumber: 1, pageSize: 100}, elevationId: %d)
                    { totalRecordCount changeEvents { eventId elevationId } } }
                """, elevationId);
        givenGraphQL(new GraphQLQuery(query), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.getChangeEventsByElevationId.totalRecordCount", is((int) tagged))
                .body("data.getChangeEventsByElevationId.changeEvents.elevationId", everyItem(is(elevationId)));

        givenGraphQL(new GraphQLQuery(query), MEMBER2_EXTERNAL_ID)
                .body("errors.extensions.reason",
                        hasItem(ExceptionReason.NOT_IN_ADMIN_AUTHORIZED_TEAMS_LIST.toString()));
    }

    @Test
    void adminElevationType_allFieldsAreNonNullInSchema() {
        givenGraphQL(new GraphQLQuery("""
                query {__type(name: "AdminElevation") {fields {name type {kind}}}}
                """), MEMBER1_EXTERNAL_ID)
                .body("errors", nullValue())
                .body("data.__type.fields.name", containsInAnyOrder("id", "reason", "startTs", "endTs"))
                .body("data.__type.fields.type.kind", everyItem(is("NON_NULL")));
    }

    @Test
    void lockForKey_outsideTransaction_failsInsteadOfSilentlyNotLocking() {
        assertThatThrownBy(() -> adminElevationRepository.lockForKey("admin-elevation:no-tx"))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
