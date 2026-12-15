// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import com.cvshealth.cap.registry.model.AuthClientRequest;
import com.cvshealth.cap.registry.model.AuthClientType;
import com.cvshealth.cap.registry.model.AuthClientView;
import com.cvshealth.cap.registry.model.AuthClientViewTeam;
import com.cvshealth.cap.registry.model.Member;
import com.cvshealth.cap.registry.model.TeamMemberRole;
import com.cvshealth.cap.registry.model.TeamView;
import com.cvshealth.cap.registry.model.TeamViewAuthClient;
import com.cvshealth.cap.registry.model.TeamViewMember;
import com.cvshealth.cap.registry.model.exception.ApiException;
import com.cvshealth.cap.registry.model.exception.ExceptionReason;
import com.cvshealth.cap.registry.model.AdminElevation;
import com.cvshealth.cap.registry.service.AdminElevationService;
import com.cvshealth.cap.registry.service.RegistryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.cvshealth.cap.registry.security.TestJwts.setJwt;
import static com.cvshealth.cap.registry.security.TestJwts.setNonUserJwt;
import static com.cvshealth.cap.registry.security.TestJwts.setUserJwt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class CustomPermissionEvaluatorTests {

    private static final List<TeamMemberRole> TEAM_AUTH_CLIENT_ROLES = List.of(TeamMemberRole.OWNER, TeamMemberRole.MEMBER);

    @Mock
    private RegistryService registryService;

    @Mock
    private AdminElevationService adminElevationService;

    @Mock
    private ElevationContextAccessor elevationContextAccessor;

    // Real service over the mocked RegistryService, so the allowlist tests below still exercise
    // the actual logic; spied so the AdminTask tests can override isCurrentCallerAdmin().
    private AdminAuthorizationService adminAuthorizationService;

    private CustomPermissionEvaluator evaluator;

    /** A pre-built active elevation used by tests that expect the override to be granted. */
    private static final AdminElevation ACTIVE_ELEVATION = AdminElevation.builder()
            .id(1L)
            .reason("test")
            .startTs(Instant.now())
            .endTs(Instant.now().plusSeconds(1800))
            .build();

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        adminAuthorizationService = spy(new AdminAuthorizationService(registryService));
        evaluator = new CustomPermissionEvaluator(registryService, adminAuthorizationService,
                adminElevationService, elevationContextAccessor);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    public void isClientIdValid_returnFalse_whenBothAreNull() {
        // when
        boolean result = CustomPermissionEvaluator.isClientIdValid(null, null);

        // then
        assertThat(result).isFalse();
    }

    @Test
    public void isClientIdValid_returnFalse_whenRequestedIsBlank() {
        // when
        boolean result = CustomPermissionEvaluator.isClientIdValid("", "authClientId");

        // then
        assertThat(result).isFalse();
    }

    @Test
    public void isClientIdValid_returnFalse_whenAuthClientIsBlank() {
        // when
        boolean result = CustomPermissionEvaluator.isClientIdValid("requestedClientId", "");

        // then
        assertThat(result).isFalse();
    }

    @Test
    public void isClientIdValid_returnTrue_whenMatch_andNoJwt() {
        // given
        SecurityContextHolder.getContext().setAuthentication(null);

        // when
        boolean result = CustomPermissionEvaluator.isClientIdValid("clientId", "clientId");

        // then
        assertThat(result).isTrue();
    }

    @Test
    public void isClientIdValid_returnFalse_whenMismatch_andNoJwt() {
        // given
        SecurityContextHolder.getContext().setAuthentication(null);

        // when
        boolean result = CustomPermissionEvaluator.isClientIdValid("clientId", "clientId-v2");

        // then
        assertThat(result).isFalse();
    }

    @Test
    public void isClientIdValid_returnTrue_whenJwtClientIdMatch() {
        // given
        String clientId = "clientId";
        String clientName = "clientId";
        setJwt(Map.of("clientId", clientId, "clientName", clientName));

        // when
        boolean result = CustomPermissionEvaluator.isClientIdValid(clientId, clientId);

        // then
        assertThat(result).isTrue();
    }

    @Test
    public void isClientIdValid_returnTrue_whenJwtClientNameMatch() {
        // given
        String clientId = "clientId-v2";
        String clientName = "clientId";
        setJwt(Map.of("clientId", clientId, "clientName", clientName));

        // when
        boolean result = CustomPermissionEvaluator.isClientIdValid(clientName, clientId);

        // then
        assertThat(result).isTrue();
    }

    @Test
    public void validateAuthorizedUser_asNonUser_handlesNullAuthClients() {
        String clientId = "snowball-client";
        setNonUserJwt(clientId);

        TeamView team = TeamView.builder().build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThrows(ApiException.class, () ->
                evaluator.hasPermission(auth, null, "Application", "create"));
    }

    @Test
    public void validateAuthorizedUser_asUser_handlesNullMembers() {
        String externalId = "user123";
        setJwt(Map.of("sub", externalId));

        TeamView team = TeamView.builder().build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThrows(ApiException.class, () ->
                evaluator.hasPermission(auth, null, "Application", "create"));
    }

    @Test
    public void createAuthClient_authClientTypeNonUser_sameTeam_allowed() {
        String callerClientId = "client-credentials-flow";
        String requestedClientId = "client-credentials-flow";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId(requestedClientId)
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isTrue();
    }

    @Test
    public void createAuthClient_authClientTypeUser_sameTeam_denied() {
        String clientId = "auth-code-flow";
        setNonUserJwt(clientId);

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(clientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId(clientId)
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(clientId).type(AuthClientType.USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(clientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);
        when(registryService.getAuthClient(clientId)).thenReturn(callerAuthClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isFalse();
    }

    @Test
    public void createAuthClient_authClientTypeUserPkce_sameTeam_denied() {
        String clientId = "auth-code-flow-pkce";
        setNonUserJwt(clientId);

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(clientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId(clientId)
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(clientId).type(AuthClientType.USER_PKCE).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(clientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);
        when(registryService.getAuthClient(clientId)).thenReturn(callerAuthClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isFalse();
    }

    @Test
    public void createAuthClient_nonUserType_differentTeam_denied() {
        String clientId = "client-credentials-flow";
        setNonUserJwt(clientId);

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(clientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-2")
                .clientId(clientId)
                .build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isFalse();
    }

    @Test
    public void createAuthClient_nonUserType_sameTeam_noPriorVersion_denied() {
        String callerClientId = "client-credentials-flow";
        String requestedClientId = "brand-new-client-id";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId(requestedClientId)
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient(requestedClientId)).thenReturn(null);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isFalse();
    }

    @Test
    public void createAuthClient_nonUserWithVersionedClientId_stripsVersionSuffix_andAllowed() {
        // Caller JWT has clientId with a version suffix but no clientName claim.
        // getClientName must strip the suffix to resolve the base client type.
        String versionedClientId = "svc-client-v2";
        String baseClientId = "svc-client";
        setJwt(Map.of("clientId", versionedClientId)); // no clientName → getSecond() is null

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(versionedClientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId("svc-client-v3")
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(baseClientId).type(AuthClientType.NON_USER).build();
        AuthClientView requestedAuthClient = AuthClientView.builder().clientId("svc-client-v3").build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(versionedClientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);
        when(registryService.getAuthClient(baseClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient("svc-client-v3")).thenReturn(requestedAuthClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isTrue();
    }

    @Test
    public void createAuthClient_nonUserWithVersionedClientId_multiDigitSuffix_stripsVersionAndAllowed() {
        String versionedClientId = "svc-client-v12";
        String baseClientId = "svc-client";
        setJwt(Map.of("clientId", versionedClientId));

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(versionedClientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId("svc-client-v13")
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(baseClientId).type(AuthClientType.NON_USER).build();
        AuthClientView requestedAuthClient = AuthClientView.builder().clientId("svc-client-v13").build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(versionedClientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);
        when(registryService.getAuthClient(baseClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient("svc-client-v13")).thenReturn(requestedAuthClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isTrue();
    }

    @Test
    public void createAuthClient_nonUserWithVersionedClientId_stripsVersionSuffix_andDenied_whenRequestedClientNotFound() {
        String versionedClientId = "svc-client-v2";
        String baseClientId = "svc-client";
        setJwt(Map.of("clientId", versionedClientId));

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(versionedClientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId("brand-new-client")
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(baseClientId).type(AuthClientType.NON_USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(versionedClientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);
        when(registryService.getAuthClient(baseClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient("brand-new-client")).thenReturn(null);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isFalse();
    }

    @Test
    public void createAuthClient_nonUserWithVersionedClientId_stripsVersionSuffix_andDenied_whenBaseTypeIsUser() {
        String versionedClientId = "user-client-v1";
        String baseClientId = "user-client";
        setJwt(Map.of("clientId", versionedClientId));

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(versionedClientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId("user-client-v2")
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(baseClientId).type(AuthClientType.USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(versionedClientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);
        when(registryService.getAuthClient(baseClientId)).thenReturn(callerAuthClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isFalse();
    }

    @Test
    public void createAuthClient_asUser_teamOwner_stillAllowed() {
        String externalId = "user-owner-123";
        setUserJwt(externalId);

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId("brand-new-client-id")
                .build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(42L).build());
        when(registryService.verifyTeamMemberRoles(eq("Team-1"), eq(42L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        boolean result = evaluator.hasPermission(auth, createRequest, "AuthClient", "create");

        assertThat(result).isTrue();
    }

    @Test
    public void createTeam_asNonUser_denied() {
        setNonUserJwt("svc-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, null, "Team", "create")).isFalse();
    }

    @Test
    public void createTeam_asUser_allowed() {
        String externalId = "human-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(900L).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, null, "Team", "create")).isTrue();
    }

    @Test
    public void createMember_asUser_allowed() {
        String externalId = "human-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(901L).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, null, "Member", "create")).isTrue();
    }

    @Test
    public void createMember_asNonUser_allowed() {
        setNonUserJwt("machine-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, null, "Member", "create")).isTrue();
    }

    @Test
    public void createApplication_asUser_whenTeamMember_allowed() {
        Long teamId = 10L;
        String externalId = "dev-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(42L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamId), eq(42L), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamId, "Application", "create")).isTrue();
    }

    @Test
    public void createApplication_asUser_whenNotOnTeam_denied() {
        Long teamId = 10L;
        String externalId = "dev-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(42L).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamId, "Application", "create")).isFalse();
    }

    @Test
    public void createTeamMember_asUser_whenTeamOwner_allowed() {
        Long teamId = 55L;
        String externalId = "owner-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(3L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamId), eq(3L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamId, "TeamMember", "create")).isTrue();
    }

    @Test
    public void createTeamMember_asUser_whenNotTeamOwner_denied() {
        Long teamId = 55L;
        String externalId = "member-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(3L).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamId, "TeamMember", "create")).isFalse();
    }

    @Test
    public void deleteTeamMember_asUser_whenTeamOwner_allowed() {
        String teamName = "team-a";
        String externalId = "owner-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(3L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(3L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "delete")).isTrue();
    }

    @Test
    public void deleteTeamMember_asUser_whenNotTeamOwner_denied() {
        String teamName = "team-a";
        String externalId = "member-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(3L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(3L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(false);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "delete")).isFalse();
    }

    @Test
    public void anyTeamRole_asUser_whenOnTeam_allowed() {
        String teamName = "team-a";
        String externalId = "viewer-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(7L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(7L), eq(CustomPermissionEvaluator.ALL_TEAM_ROLES))).thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "any-team-role")).isTrue();
    }

    @Test
    public void anyTeamRole_asUser_whenNotOnTeam_denied() {
        String teamName = "team-a";
        String externalId = "outsider";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(8L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(8L), eq(CustomPermissionEvaluator.ALL_TEAM_ROLES))).thenReturn(false);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "any-team-role")).isFalse();
    }

    @Test
    public void anyTeamRole_asNonUser_denied() {
        setNonUserJwt("some-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "team-a", "TeamMember", "any-team-role")).isFalse();
        verify(registryService, never()).verifyTeamAuthClientRoles(anyString(), anyString(), anyList());
        verify(registryService, never()).verifyTeamMemberRoles(anyString(), anyLong(), anyList());
    }

    @Test
    public void anyTeamRole_onNonTeamMemberTarget_denied() {
        String externalId = "viewer-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(7L).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "team-a", "Team", "any-team-role")).isFalse();
    }

    @Test
    public void createApplicationTransfer_asUser_whenTeamOwner_allowed() {
        Long teamId = 88L;
        String externalId = "owner-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(8L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamId), eq(8L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamId, "ApplicationTransfer", "create")).isTrue();
    }

    @Test
    public void createApplicationTransfer_asUser_whenNotTeamOwner_denied() {
        Long teamId = 88L;
        String externalId = "member-user";
        setUserJwt(externalId);
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(8L).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamId, "ApplicationTransfer", "create")).isFalse();
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
    }

    @Test
    public void createAuthClient_asUser_notTeamOwner_denied() {
        String externalId = "plain-member";
        setUserJwt(externalId);
        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId("new-client")
                .build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(42L).build());
        when(registryService.verifyTeamMemberRoles(eq("Team-1"), eq(42L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(false);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, createRequest, "AuthClient", "create")).isFalse();
    }

    @Test
    public void createAuthClient_nonUser_getAuthClientTypeThrows_denied() {
        String callerClientId = "client-credentials-flow";
        String requestedClientId = "client-credentials-flow";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        AuthClientRequest createRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId(requestedClientId)
                .build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(null);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, createRequest, "AuthClient", "create")).isFalse();
    }

    @Test
    public void createAuthClient_nonUser_targetNotAuthClientRequest_denied() {
        String callerClientId = "client-credentials-flow";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient authClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().name("Team-1").authClients(List.of(authClient)).members(List.of()).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES)))
                .thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "Team-1", "AuthClient", "create")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenCallerIsAuthClient_typeNonUser() {
        setNonUserJwt("credentials-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "target-client-id", "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenCallerIsAuthClient_typeUser() {
        setNonUserJwt("user-flow-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "target-client-id", "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenCallerIsAuthClient_typeUserPkce() {
        setNonUserJwt("user-pkce-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "target-client-id", "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_allowed_whenNonUserCaller_sameTeam_targetIsUser() {
        String callerClientId = "non-user-client";
        String targetClientId = "user-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER)
                .teamName("Team-1")
                .build();
        AuthClientViewTeam sharedTeam = AuthClientViewTeam.builder().name("Team-1").build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).teams(List.of(sharedTeam)).build();
        AuthClientView existingTargetClient = AuthClientView.builder().clientId(targetClientId).type(AuthClientType.USER).teams(List.of(sharedTeam)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient(targetClientId)).thenReturn(existingTargetClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isTrue();
    }

    @Test
    public void updateAuthClient_allowed_whenNonUserCaller_sameTeam_targetIsUserPkce() {
        String callerClientId = "non-user-client";
        String targetClientId = "user-pkce-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER_PKCE)
                .teamName("Team-1")
                .build();
        AuthClientViewTeam sharedTeam = AuthClientViewTeam.builder().name("Team-1").build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).teams(List.of(sharedTeam)).build();
        AuthClientView existingTargetClient = AuthClientView.builder().clientId(targetClientId).type(AuthClientType.USER_PKCE).teams(List.of(sharedTeam)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient(targetClientId)).thenReturn(existingTargetClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isTrue();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_differentTeam_targetIsUser() {
        String callerClientId = "non-user-client";
        String targetClientId = "user-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER)
                .teamName("Other-Team")
                .build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Other-Team"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(false);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_sameTeam_targetIsNonUser() {
        String callerClientId = "non-user-client";
        String targetClientId = "another-non-user-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.NON_USER)
                .teamName("Team-1")
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).build();
        AuthClientView existingTargetClient = AuthClientView.builder().clientId(targetClientId).type(AuthClientType.NON_USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient(targetClientId)).thenReturn(existingTargetClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_sameTeam_existingTargetClientNotFound() {
        // NON_USER caller on same team, but the target auth client does not exist in the registry
        String callerClientId = "non-user-client";
        String targetClientId = "user-client-to-update";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER)
                .teamName("Team-1")
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient(targetClientId)).thenReturn(null);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_sameTeam_callerIsUserType() {
        // Caller JWT is non-user auth but the registered auth client type is USER, not NON_USER
        String callerClientId = "user-type-client";
        String targetClientId = "another-user-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER)
                .teamName("Team-1")
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_sameTeam_callerAuthClientNotFound() {
        // NON_USER caller on same team, but resolveCallingAuthClientType returns null (caller not in registry)
        String callerClientId = "unknown-non-user-client";
        String targetClientId = "user-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER)
                .teamName("Team-1")
                .build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(null);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_sameTeam_targetNotAuthClientRequest() {
        // NON_USER caller passes a plain String (reset-secret flow); getRequestedAuthClient returns null → denied
        String callerClientId = "non-user-client";
        String stringTarget = "target-client-id";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq(stringTarget), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, stringTarget, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_callerHasNoTeams_targetIsUser() {
        // NON_USER caller has no teams registered → isAuthClientAssociatedWithTeam returns false
        String callerClientId = "non-user-client";
        String targetClientId = "user-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER)
                .teamName("Team-1")
                .build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).teams(List.of()).build();
        AuthClientViewTeam targetTeam = AuthClientViewTeam.builder().name("Team-1").build();
        AuthClientView existingTargetClient = AuthClientView.builder().clientId(targetClientId).type(AuthClientType.USER).teams(List.of(targetTeam)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient(targetClientId)).thenReturn(existingTargetClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_targetHasNoTeams_targetIsUser() {
        // Target auth client has no teams registered → isAuthClientAssociatedWithTeam returns false
        String callerClientId = "non-user-client";
        String targetClientId = "user-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER)
                .teamName("Team-1")
                .build();
        AuthClientViewTeam callerTeam = AuthClientViewTeam.builder().name("Team-1").build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).teams(List.of(callerTeam)).build();
        AuthClientView existingTargetClient = AuthClientView.builder().clientId(targetClientId).type(AuthClientType.USER).teams(List.of()).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient(targetClientId)).thenReturn(existingTargetClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_denied_whenNonUserCaller_callerAndTargetOnDifferentTeams() {
        // Caller and target share no common team → isAuthClientAssociatedWithTeam returns false
        String callerClientId = "non-user-client";
        String targetClientId = "user-client";
        setNonUserJwt(callerClientId);

        TeamViewAuthClient callerViewAuthClient = TeamViewAuthClient.builder().clientId(callerClientId).build();
        TeamView team = TeamView.builder().authClients(List.of(callerViewAuthClient)).members(List.of()).build();

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .clientId(targetClientId)
                .type(AuthClientType.USER)
                .teamName("Team-1")
                .build();
        AuthClientViewTeam callerTeam = AuthClientViewTeam.builder().name("Team-1").build();
        AuthClientViewTeam targetTeam = AuthClientViewTeam.builder().name("Team-2").build();
        AuthClientView callerAuthClient = AuthClientView.builder().clientId(callerClientId).type(AuthClientType.NON_USER).teams(List.of(callerTeam)).build();
        AuthClientView existingTargetClient = AuthClientView.builder().clientId(targetClientId).type(AuthClientType.USER).teams(List.of(targetTeam)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamAuthClientRoles(eq("Team-1"), eq(callerClientId), eq(TEAM_AUTH_CLIENT_ROLES))).thenReturn(true);
        when(registryService.getAuthClient(callerClientId)).thenReturn(callerAuthClient);
        when(registryService.getAuthClient(targetClientId)).thenReturn(existingTargetClient);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_allowed_whenUserCaller_isTeamOwner_withAuthClientRequest() {
        // Human user who is a team OWNER updates an auth client via full AuthClientRequest
        String externalId = "team-owner-user";
        setUserJwt(externalId);

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId("existing-client")
                .build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(10L).build());
        when(registryService.verifyAuthClientMemberRoles(eq("existing-client"), eq(10L), eq(TeamMemberRole.OWNER))).thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isTrue();
    }

    @Test
    public void updateAuthClient_denied_whenUserCaller_isNotTeamOwner_withAuthClientRequest() {
        // Human user who is only a MEMBER (not OWNER) cannot update an auth client via AuthClientRequest
        String externalId = "plain-member-user";
        setUserJwt(externalId);

        AuthClientRequest updateRequest = AuthClientRequest.builder()
                .teamName("Team-1")
                .clientId("existing-client")
                .build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(11L).build());
        when(registryService.verifyAuthClientMemberRoles(eq("existing-client"), eq(11L), eq(TeamMemberRole.OWNER))).thenReturn(false);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, updateRequest, "AuthClient", "update")).isFalse();
    }

    @Test
    public void updateAuthClient_allowed_whenUserCaller_isTeamOwner_withStringClientId() {
        // Human user who is a team OWNER resets an auth client secret (String clientId target)
        String externalId = "team-owner-user";
        String clientId = "existing-client";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(20L).build());
        when(registryService.verifyAuthClientMemberRoles(eq(clientId), eq(20L), eq(TeamMemberRole.OWNER))).thenReturn(true);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, clientId, "AuthClient", "update")).isTrue();
    }

    @Test
    public void updateAuthClient_denied_whenUserCaller_isNotTeamOwner_withStringClientId() {
        // Human user who is not the team OWNER cannot reset an auth client secret
        String externalId = "plain-member-user";
        String clientId = "existing-client";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(21L).build());
        when(registryService.verifyAuthClientMemberRoles(eq(clientId), eq(21L), eq(TeamMemberRole.OWNER))).thenReturn(false);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, clientId, "AuthClient", "update")).isFalse();
    }

    @Test
    public void deleteAuthClient_denied_whenCallerIsAuthClient_typeNonUser() {
        setNonUserJwt("credentials-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "target-client-id", "AuthClient", "delete")).isFalse();
    }

    @Test
    public void deleteAuthClient_denied_whenCallerIsAuthClient_typeUser() {
        setNonUserJwt("user-flow-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "target-client-id", "AuthClient", "delete")).isFalse();
    }

    @Test
    public void deleteAuthClient_denied_whenCallerIsAuthClient_typeUserPkce() {
        setNonUserJwt("user-pkce-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "target-client-id", "AuthClient", "delete")).isFalse();
    }

    @Test
    public void modifyAiEnabled_asApplicationOwner_authorized() {
        // given
        String externalId = "user123";
        Long memberId = 1L;
        String applicationName = "test-app";
        setJwt(Map.of("externalId", externalId));

        TeamViewMember teamMember = TeamViewMember.builder().externalId(externalId).build();
        TeamView team = TeamView.builder().members(List.of(teamMember)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyApplicationRoles(applicationName, memberId, List.of(TeamMemberRole.OWNER)))
                .thenReturn(true);
        when(registryService.getMemberByExternalId(externalId))
                .thenReturn(Member.builder().id(memberId).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // when
        boolean result = evaluator.hasPermission(auth, applicationName, "Application", "modify-ai-enabled");

        // then
        assertThat(result).isTrue();
    }

    @Test
    public void modifyAiEnabled_asApplicationMember_unauthorized() {
        // given
        String externalId = "user123";
        Long memberId = 1L;
        String applicationName = "test-app";
        setJwt(Map.of("externalId", externalId));

        TeamViewMember teamMember = TeamViewMember.builder().externalId(externalId).build();
        TeamView team = TeamView.builder().members(List.of(teamMember)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyApplicationRoles(applicationName, memberId, List.of(TeamMemberRole.OWNER)))
                .thenReturn(false);
        when(registryService.getMemberByExternalId(externalId))
                .thenReturn(Member.builder().id(memberId).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // when
        boolean result = evaluator.hasPermission(auth, applicationName, "Application", "modify-ai-enabled");

        // then
        assertThat(result).isFalse();
    }

    @Test
    public void modifyAiEnabled_asTeamOwner_authorized() {
        // given
        String externalId = "user123";
        Long memberId = 1L;
        String teamName = "test-team";
        setJwt(Map.of("externalId", externalId));

        TeamViewMember teamMember = TeamViewMember.builder().externalId(externalId).build();
        TeamView team = TeamView.builder().members(List.of(teamMember)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamMemberRoles(teamName, memberId, List.of(TeamMemberRole.OWNER)))
                .thenReturn(true);
        when(registryService.getMemberByExternalId(externalId))
                .thenReturn(Member.builder().id(memberId).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // when
        boolean result = evaluator.hasPermission(auth, teamName, "Team", "modify-ai-enabled");

        // then
        assertThat(result).isTrue();
    }

    @Test
    public void modifyAiEnabled_asTeamMember_unauthorized() {
        // given
        String externalId = "user123";
        Long memberId = 1L;
        String teamName = "test-team";
        setJwt(Map.of("externalId", externalId));

        TeamViewMember teamMember = TeamViewMember.builder().externalId(externalId).build();
        TeamView team = TeamView.builder().members(List.of(teamMember)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamMemberRoles(teamName, memberId, List.of(TeamMemberRole.OWNER)))
                .thenReturn(false);
        when(registryService.getMemberByExternalId(externalId))
                .thenReturn(Member.builder().id(memberId).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // when
        boolean result = evaluator.hasPermission(auth, teamName, "Team", "modify-ai-enabled");

        // then
        assertThat(result).isFalse();
    }

    // -------------------------------------------------------------------------
    // AdminTask / run — validateAdminAuthorizedUser delegates to AdminAuthorizationService
    // -------------------------------------------------------------------------

    @Test
    public void adminTask_run_throwsApiException_whenNotAdmin() {
        // AdminAuthorizationService.isCurrentCallerAdmin() returns false → evaluator must throw
        String externalId = "non-admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(99L).build());
        doReturn(false).when(adminAuthorizationService).isCurrentCallerAdmin();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThrows(ApiException.class, () -> evaluator.hasPermission(auth, null, "AdminTask", "run"));
    }

    @Test
    public void adminTask_run_returnsTrue_whenAdmin() {
        // AdminAuthorizationService.isCurrentCallerAdmin() returns true → permission granted
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(1L).build());
        doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, null, "AdminTask", "run")).isTrue();
    }

    // -------------------------------------------------------------------------
    // TeamMember admin override — create
    // -------------------------------------------------------------------------

    @Test
    public void createTeamMember_asAdmin_notTeamOwner_allowed() {
        // Admin user who is NOT owner of the team can create a team member via admin override
        String teamName = "other-team";
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(50L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(false); // NOT owner
        doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin(); // IS admin
        when(adminElevationService.getActiveElevation()).thenReturn(Optional.of(ACTIVE_ELEVATION));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "create")).isTrue();
        // the override is remembered for this team so only its audit entries are tagged
        verify(elevationContextAccessor).mark(1L, teamName);
    }

    @Test
    public void createTeamMember_asNonUserMachine_adminOverride_denied() {
        // Machine clients (non-user) never receive the admin override.
        // lenient() allows the stub to be declared as documentation without causing
        // UnnecessaryStubbingException — the verify(never()) assertion below confirms
        // that the stub is indeed never invoked.
        String clientId = "svc-client";
        setNonUserJwt(clientId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        // isCurrentCallerAdmin would return true if called, but isNonUser short-circuits first
        lenient().doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "any-team", "TeamMember", "create")).isFalse();
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
    }

    @Test
    public void createApplicationTransfer_asAdmin_notOwner_still_denied() {
        // Admin override applies only to TeamMember, not ApplicationTransfer.
        // lenient() avoids UnnecessaryStubbingException: the stub is never called because
        // the admin override is never consulted for ApplicationTransfer.
        Long teamId = 99L;
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamId), eq(50L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(false);
        lenient().doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamId, "ApplicationTransfer", "create")).isFalse();
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
    }

    // -------------------------------------------------------------------------
    // TeamMember admin override — update
    // -------------------------------------------------------------------------

    @Test
    public void updateTeamMember_asAdmin_notTeamOwner_allowed() {
        // Admin user who is NOT owner of the team can update a team member via admin override
        String teamName = "other-team";
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(50L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(false); // NOT owner
        doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin(); // IS admin
        when(adminElevationService.getActiveElevation()).thenReturn(Optional.of(ACTIVE_ELEVATION));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "update")).isTrue();
        verify(elevationContextAccessor).mark(1L, teamName);
    }

    @Test
    public void updateApplicationTransfer_asAdmin_notOwner_still_denied() {
        // Admin override applies only to TeamMember, not ApplicationTransfer.
        Long teamId = 99L;
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamId), eq(50L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(false);
        lenient().doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamId, "ApplicationTransfer", "update")).isFalse();
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
    }

    // -------------------------------------------------------------------------
    // TeamMember admin override — delete
    // -------------------------------------------------------------------------

    @Test
    public void deleteTeamMember_asAdmin_notTeamOwner_allowed() {
        // Admin user who is NOT owner of the team can delete a team member via admin override
        String teamName = "other-team";
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(50L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(false); // NOT owner
        doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin(); // IS admin
        when(adminElevationService.getActiveElevation()).thenReturn(Optional.of(ACTIVE_ELEVATION));

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "delete")).isTrue();
        verify(elevationContextAccessor).mark(1L, teamName);
    }

    @Test
    public void deleteTeamMember_asNonUserMachine_adminOverride_denied() {
        // Machine clients (non-user) never receive the admin override for delete.
        // lenient() allows the stub to be declared as documentation without causing
        // UnnecessaryStubbingException — the verify(never()) assertion confirms the stub
        // is never invoked because isNonUser short-circuits first.
        String clientId = "svc-client";
        setNonUserJwt(clientId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        // isCurrentCallerAdmin would return true if called, but isNonUser short-circuits first
        lenient().doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "any-team", "TeamMember", "delete")).isFalse();
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
    }

    @Test
    public void deleteTeamMember_asAdmin_ownerCheckPassesFirst_adminNotCalled() {
        // When the caller IS the team OWNER the owner check passes and isCurrentCallerAdmin is never called
        String teamName = "team-a";
        String externalId = "owner-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(3L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(3L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(true); // IS owner → admin check must be skipped

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "delete")).isTrue();
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
    }

    // -------------------------------------------------------------------------
    // Admin override requires active elevation
    // -------------------------------------------------------------------------

    @Test
    public void createTeamMember_asAdmin_noActiveElevation_denied() {
        // Admin user without an active elevation is denied the override
        String teamName = "other-team";
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());
        when(registryService.verifyTeamMemberRoles(eq(teamName), eq(50L), eq(List.of(TeamMemberRole.OWNER))))
                .thenReturn(false); // NOT owner
        doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin(); // IS admin
        when(adminElevationService.getActiveElevation()).thenReturn(Optional.empty()); // NO elevation

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, teamName, "TeamMember", "create")).isFalse();
        verify(elevationContextAccessor, never()).mark(anyLong(), any());
    }

    // -------------------------------------------------------------------------
    // Admin override boundaries — only TeamMember is overridable
    // -------------------------------------------------------------------------

    @Test
    void deleteTeam_asElevatedAdmin_notOwner_stillDenied() {
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());
        // verifyTeamMemberRoles is unstubbed → false (NOT owner); the admin stub must never be consulted
        lenient().doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "other-team", "Team", "delete")).isFalse();
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
        verify(elevationContextAccessor, never()).mark(anyLong(), any());
    }

    @Test
    void updateApplication_asElevatedAdmin_notOwner_stillDenied() {
        String externalId = "admin-user";
        setUserJwt(externalId);

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());
        // verifyApplicationRoles is unstubbed → false (NOT owner/member)
        lenient().doReturn(true).when(adminAuthorizationService).isCurrentCallerAdmin();

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        assertThat(evaluator.hasPermission(auth, "other-app", "Application", "update")).isFalse();
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
        verify(elevationContextAccessor, never()).mark(anyLong(), any());
    }

    @Test
    void createTeamMember_asAdmin_notOnAuthorizedTeamsAllowlist_throwsBeforeOverride() {
        // The environment allowlist is enforced before any permission, admin override included.
        String externalId = "admin-user";
        setUserJwt(externalId);

        TeamView allowlistedTeam = TeamView.builder()
                .members(List.of(TeamViewMember.builder().externalId("someone-else").build()))
                .build();
        when(registryService.getAuthorizedTeams()).thenReturn(List.of(allowlistedTeam));
        when(registryService.getMemberByExternalId(externalId)).thenReturn(Member.builder().id(50L).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        ApiException ex = assertThrows(ApiException.class,
                () -> evaluator.hasPermission(auth, "other-team", "TeamMember", "create"));
        assertThat(ex.getReason()).isEqualTo(ExceptionReason.NOT_IN_AUTHORIZED_TEAMS_LIST);
        verify(adminAuthorizationService, never()).isCurrentCallerAdmin();
        verify(elevationContextAccessor, never()).mark(anyLong(), any());
    }

    @Test
    public void modifyPagingChannels_asNonUser_denied() {
        // given
        setNonUserJwt("svc-client");
        when(registryService.getAuthorizedTeams()).thenReturn(List.of());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // when
        boolean result = evaluator.hasPermission(auth, "test-team", "Team", "modify-paging-channels");

        // then
        assertThat(result).isFalse();
    }

    @Test
    public void modifyPagingChannels_create_nullId_allowed() {
        // given
        String externalId = "user123";
        setJwt(Map.of("externalId", externalId));

        when(registryService.getAuthorizedTeams()).thenReturn(List.of());
        when(registryService.getMemberByExternalId(externalId))
                .thenReturn(Member.builder().id(1L).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // when
        boolean result = evaluator.hasPermission(auth, null, "Team", "modify-paging-channels");

        // then
        assertThat(result).isTrue();
    }

    @Test
    public void modifyPagingChannels_asTeamOwner_authorized() {
        // given
        String externalId = "user123";
        Long memberId = 1L;
        String teamName = "test-team";
        setJwt(Map.of("externalId", externalId));

        TeamViewMember teamMember = TeamViewMember.builder().externalId(externalId).build();
        TeamView team = TeamView.builder().members(List.of(teamMember)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamMemberRoles(teamName, memberId, List.of(TeamMemberRole.OWNER)))
                .thenReturn(true);
        when(registryService.getMemberByExternalId(externalId))
                .thenReturn(Member.builder().id(memberId).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // when
        boolean result = evaluator.hasPermission(auth, teamName, "Team", "modify-paging-channels");

        // then
        assertThat(result).isTrue();
    }

    @Test
    public void modifyPagingChannels_asTeamMember_unauthorized() {
        // given
        String externalId = "user123";
        Long memberId = 1L;
        String teamName = "test-team";
        setJwt(Map.of("externalId", externalId));

        TeamViewMember teamMember = TeamViewMember.builder().externalId(externalId).build();
        TeamView team = TeamView.builder().members(List.of(teamMember)).build();

        when(registryService.getAuthorizedTeams()).thenReturn(List.of(team));
        when(registryService.verifyTeamMemberRoles(teamName, memberId, List.of(TeamMemberRole.OWNER)))
                .thenReturn(false);
        when(registryService.getMemberByExternalId(externalId))
                .thenReturn(Member.builder().id(memberId).build());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        // when
        boolean result = evaluator.hasPermission(auth, teamName, "Team", "modify-paging-channels");

        // then
        assertThat(result).isFalse();
    }
}
