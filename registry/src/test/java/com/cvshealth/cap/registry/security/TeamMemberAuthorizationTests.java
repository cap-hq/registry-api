// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import com.cvshealth.cap.registry.model.Member;
import com.cvshealth.cap.registry.model.exception.ExceptionReason;
import com.cvshealth.cap.registry.model.exception.RecordNotFoundException;
import com.cvshealth.cap.registry.service.MemberService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.core.Authentication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TeamMemberAuthorizationTests {
    private static final String TEAM = "team-a";
    private static final String CALLER_EXTERNAL_ID = "caller-guid";
    private static final String CALLER_ALIAS = "caller";
    private static final String OTHER_EXTERNAL_ID = "other-guid";

    @Mock
    private PermissionEvaluator permissionEvaluator;

    @Mock
    private MemberService memberService;

    @Mock
    private Authentication authentication;

    @InjectMocks
    private TeamMemberAuthorization teamMemberAuth;

    /** Stubs {@code TeamMember/delete} (team OWNER or elevated admin; indistinguishable here). */
    private void givenCanManageTeamMembers(boolean allowed) {
        when(permissionEvaluator.hasPermission(authentication, TEAM, "TeamMember", "delete")).thenReturn(allowed);
    }

    private void givenOnTeam(boolean onTeam) {
        when(permissionEvaluator.hasPermission(authentication, TEAM, "TeamMember", "any-team-role")).thenReturn(onTeam);
    }

    private void givenCaller() {
        when(authentication.getPrincipal()).thenReturn(CALLER_EXTERNAL_ID);
    }

    private static Member memberWithExternalId(String externalId) {
        return Member.builder().externalId(externalId).build();
    }

    @Test
    void owner_canRemoveAnyone_withoutResolvingTarget() {
        givenCanManageTeamMembers(true);

        assertThat(teamMemberAuth.canRemoveTeamMemberByExternalId(authentication, TEAM, OTHER_EXTERNAL_ID)).isTrue();
        verifyNoInteractions(memberService);
    }

    @Test
    void nonOwner_removingSelfByExternalId_whenOnTeam_allowed() {
        givenCanManageTeamMembers(false);
        givenOnTeam(true);
        givenCaller();
        when(memberService.getMemberByExternalId(CALLER_EXTERNAL_ID)).thenReturn(memberWithExternalId(CALLER_EXTERNAL_ID));

        assertThat(teamMemberAuth.canRemoveTeamMemberByExternalId(authentication, TEAM, CALLER_EXTERNAL_ID)).isTrue();
    }

    @Test
    void nonOwner_removingSelfByAlias_whenOnTeam_allowed() {
        givenCanManageTeamMembers(false);
        givenOnTeam(true);
        givenCaller();
        when(memberService.getMemberByExternalAlias(CALLER_ALIAS)).thenReturn(memberWithExternalId(CALLER_EXTERNAL_ID));

        assertThat(teamMemberAuth.canRemoveTeamMemberByExternalAlias(authentication, TEAM, CALLER_ALIAS)).isTrue();
    }

    @Test
    void nonOwner_removingSomeoneElse_denied() {
        givenCanManageTeamMembers(false);
        givenOnTeam(true);
        givenCaller();
        when(memberService.getMemberByExternalId(OTHER_EXTERNAL_ID)).thenReturn(memberWithExternalId(OTHER_EXTERNAL_ID));

        assertThat(teamMemberAuth.canRemoveTeamMemberByExternalId(authentication, TEAM, OTHER_EXTERNAL_ID)).isFalse();
    }

    @Test
    void aliasLookup_resolvesByAliasOnly_soCallerExternalIdAsAlias_isNotSelf() {
        // another member's alias equals the caller's externalId: the alias mutation would delete that member
        givenCanManageTeamMembers(false);
        givenOnTeam(true);
        givenCaller();
        when(memberService.getMemberByExternalAlias(CALLER_EXTERNAL_ID)).thenReturn(memberWithExternalId(OTHER_EXTERNAL_ID));

        assertThat(teamMemberAuth.canRemoveTeamMemberByExternalAlias(authentication, TEAM, CALLER_EXTERNAL_ID)).isFalse();
        verify(memberService, never()).getMemberByExternalId(CALLER_EXTERNAL_ID);
    }

    @Test
    void unknownTarget_whenOnTeam_deniedInsteadOfNotFound() {
        givenCanManageTeamMembers(false);
        givenOnTeam(true);
        when(memberService.getMemberByExternalAlias("no-such-alias"))
                .thenThrow(new RecordNotFoundException(ExceptionReason.MEMBER_NOT_FOUND));

        assertThat(teamMemberAuth.canRemoveTeamMemberByExternalAlias(authentication, TEAM, "no-such-alias")).isFalse();
    }

    @Test
    void notOnTeam_denied_withoutResolvingTarget() {
        givenCanManageTeamMembers(false);
        givenOnTeam(false);

        assertThat(teamMemberAuth.canRemoveTeamMemberByExternalAlias(authentication, TEAM, "anything")).isFalse();
        verifyNoInteractions(memberService);
    }
}
