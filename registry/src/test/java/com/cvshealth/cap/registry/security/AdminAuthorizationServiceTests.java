// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import com.cvshealth.cap.registry.model.TeamMemberRole;
import com.cvshealth.cap.registry.model.TeamView;
import com.cvshealth.cap.registry.model.TeamViewAuthClient;
import com.cvshealth.cap.registry.model.TeamViewMember;
import com.cvshealth.cap.registry.service.RegistryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;

import static com.cvshealth.cap.registry.security.TestJwts.setJwt;
import static com.cvshealth.cap.registry.security.TestJwts.setNonUserJwt;
import static com.cvshealth.cap.registry.security.TestJwts.setUserJwt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminAuthorizationServiceTests {

    @Mock
    private RegistryService registryService;

    @InjectMocks
    private AdminAuthorizationService adminAuthorizationService;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // -------------------------------------------------------------------------
    // isCurrentCallerAdmin — human users
    // -------------------------------------------------------------------------

    @Test
    void isCurrentCallerAdmin_returnsTrue_whenOwner() {
        String externalId = "admin-owner-user";
        setUserJwt(externalId);

        TeamViewMember owner = TeamViewMember.builder()
                .externalId(externalId)
                .role(TeamMemberRole.OWNER)
                .build();
        TeamView adminTeam = TeamView.builder().members(List.of(owner)).build();

        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(adminTeam));

        assertThat(adminAuthorizationService.isCurrentCallerAdmin()).isTrue();
    }

    @Test
    void isCurrentCallerAdmin_returnsTrue_whenMember() {
        String externalId = "admin-member-user";
        setUserJwt(externalId);

        TeamViewMember member = TeamViewMember.builder()
                .externalId(externalId)
                .role(TeamMemberRole.MEMBER)
                .build();
        TeamView adminTeam = TeamView.builder().members(List.of(member)).build();

        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(adminTeam));

        assertThat(adminAuthorizationService.isCurrentCallerAdmin()).isTrue();
    }

    @Test
    void isCurrentCallerAdmin_returnsFalse_whenViewer() {
        String externalId = "viewer-user";
        setUserJwt(externalId);

        TeamViewMember viewer = TeamViewMember.builder()
                .externalId(externalId)
                .role(TeamMemberRole.VIEWER)
                .build();
        TeamView adminTeam = TeamView.builder().members(List.of(viewer)).build();

        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(adminTeam));

        assertThat(adminAuthorizationService.isCurrentCallerAdmin()).isFalse();
    }

    @Test
    void isCurrentCallerAdmin_returnsFalse_whenNotOnAdminTeam() {
        String externalId = "non-admin-user";
        setUserJwt(externalId);

        TeamViewMember otherMember = TeamViewMember.builder()
                .externalId("someone-else")
                .role(TeamMemberRole.OWNER)
                .build();
        TeamView adminTeam = TeamView.builder().members(List.of(otherMember)).build();

        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(adminTeam));

        assertThat(adminAuthorizationService.isCurrentCallerAdmin()).isFalse();
    }

    @Test
    void isCurrentCallerAdmin_returnsFalse_whenEmptyTeamList() {
        setUserJwt("any-user");

        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of());

        assertThat(adminAuthorizationService.isCurrentCallerAdmin()).isFalse();
    }

    @Test
    void isCurrentCallerAdmin_returnsFalse_forNonUserMachineClient() {
        // machine client JWT (clientId claim present, no externalId) — isNonUserJwt() == true
        setNonUserJwt("machine-svc-client");

        // Same rule as before the refactor: the clientId is matched against team members,
        // and an ordinary machine client is not one.
        TeamViewMember owner = TeamViewMember.builder()
                .externalId("some-human")
                .role(TeamMemberRole.OWNER)
                .build();
        TeamView team = TeamView.builder().members(List.of(owner)).build();
        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(team));

        assertThat(adminAuthorizationService.isCurrentCallerAdmin()).isFalse();
    }

    @Test
    void isCurrentCallerAdmin_returnsFalse_whenMemberExternalIdIsNull() {
        // A TeamViewMember with a null externalId must not cause an NPE
        String externalId = "real-user";
        setUserJwt(externalId);

        TeamViewMember nullIdMember = TeamViewMember.builder()
                .externalId(null)
                .role(TeamMemberRole.OWNER)
                .build();
        TeamView adminTeam = TeamView.builder().members(List.of(nullIdMember)).build();

        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(adminTeam));

        assertThat(adminAuthorizationService.isCurrentCallerAdmin()).isFalse();
    }

    @Test
    void isCurrentCallerAdmin_returnsFalse_whenTeamMembersListIsNull() {
        // TeamView.getMembers() == null should not cause an NPE
        setUserJwt("any-user");

        TeamView adminTeamWithNullMembers = TeamView.builder().members(null).build();

        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(adminTeamWithNullMembers));

        assertThat(adminAuthorizationService.isCurrentCallerAdmin()).isFalse();
    }

    // -------------------------------------------------------------------------
    // isCurrentCallerInAuthorizedTeams / canCurrentCallerRunAdminTasks
    // -------------------------------------------------------------------------

    @Test
    void allowlist_allowsEveryone_whenEmpty() {
        setUserJwt("anyone");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isTrue();
    }

    @Test
    void allowlist_allowsUser_onAnAllowlistedTeamInAnyRole() {
        setUserJwt("viewer-user");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(teamWith("viewer-user", TeamMemberRole.VIEWER)));

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isTrue();
    }

    @Test
    void allowlist_rejectsUser_notOnAnyAllowlistedTeam() {
        setUserJwt("outsider");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(teamWith("someone-else", TeamMemberRole.OWNER)));

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isFalse();
    }

    @Test
    void allowlist_matchesMachineClient_onTeamAuthClientId() {
        setNonUserJwt("svc-client");
        TeamView team = TeamView.builder()
                .authClients(List.of(TeamViewAuthClient.builder().clientId("svc-client").build()))
                .build();
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isTrue();
    }

    @Test
    void allowlist_matchesMachineClient_onClientNameClaim() {
        setJwt(Map.of("clientId", "svc-client-id", "clientName", "svc-client-name"));
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(teamWithAuthClient("svc-client-name")));

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isTrue();
    }

    @Test
    void allowlist_rejectsMachineClient_notOnAnyAllowlistedTeam() {
        setNonUserJwt("outsider-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(teamWithAuthClient("svc-client")));

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isFalse();
    }

    @Test
    void allowlist_skipsAuthClient_withNullClientId() {
        setNonUserJwt("svc-client");
        TeamView team = TeamView.builder()
                .authClients(List.of(
                        TeamViewAuthClient.builder().clientId(null).build(),
                        TeamViewAuthClient.builder().clientId("svc-client").build()))
                .build();
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isTrue();
    }

    @Test
    void allowlist_rejectsMachineClient_whenTeamAuthClientsListIsNull() {
        setNonUserJwt("svc-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(TeamView.builder().authClients(null).build()));

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isFalse();
    }

    @Test
    void allowlist_rejectsMachineClient_whenNoJwtPresent() {
        // No authentication → getAuthClientIdAndName() is null → must fail closed, not NPE
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(teamWithAuthClient("svc-client")));

        assertThat(adminAuthorizationService.isCurrentCallerInAuthorizedTeams()).isFalse();
    }

    @Test
    void canRunAdminTasks_isFalse_forMachineClientNotOnAllowlist() {
        // canCurrentCallerRunAdminTasks derives isNonUser from the JWT itself, so a machine client
        // must be checked against team auth clients, not team members.
        setNonUserJwt("svc-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(teamWith("svc-client", TeamMemberRole.OWNER)));

        assertThat(adminAuthorizationService.canCurrentCallerRunAdminTasks()).isFalse();
    }

    @Test
    void canRunAdminTasks_isTrue_whenAllowlistedAndAdmin() {
        setUserJwt("admin-user");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(teamWith("admin-user", TeamMemberRole.VIEWER)));
        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(teamWith("admin-user", TeamMemberRole.OWNER)));

        assertThat(adminAuthorizationService.canCurrentCallerRunAdminTasks()).isTrue();
    }

    @Test
    void canRunAdminTasks_isFalse_whenAdminButNotAllowlisted() {
        // The case the isAdmin query exists to get right: admin-team OWNER, but blocked by the env allowlist.
        setUserJwt("admin-user");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(teamWith("someone-else", TeamMemberRole.OWNER)));

        assertThat(adminAuthorizationService.canCurrentCallerRunAdminTasks()).isFalse();
    }

    @Test
    void canRunAdminTasks_isFalse_whenAllowlistedButNotAdmin() {
        setUserJwt("plain-user");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getAdminAuthorizedTeams()).thenReturn(List.of(teamWith("plain-user", TeamMemberRole.VIEWER)));

        assertThat(adminAuthorizationService.canCurrentCallerRunAdminTasks()).isFalse();
    }

    private static TeamView teamWith(String externalId, TeamMemberRole role) {
        return TeamView.builder()
                .members(List.of(TeamViewMember.builder().externalId(externalId).role(role).build()))
                .build();
    }

    private static TeamView teamWithAuthClient(String clientId) {
        return TeamView.builder()
                .authClients(List.of(TeamViewAuthClient.builder().clientId(clientId).build()))
                .build();
    }
}
