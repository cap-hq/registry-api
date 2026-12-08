// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import com.cvshealth.cap.registry.model.Member;
import com.cvshealth.cap.registry.model.exception.RecordNotFoundException;
import com.cvshealth.cap.registry.service.MemberService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

import static com.cvshealth.cap.registry.security.CustomPermissionEvaluator.PERMISSION_ANY_TEAM_ROLE;
import static com.cvshealth.cap.registry.security.CustomPermissionEvaluator.PERMISSION_DELETE;
import static com.cvshealth.cap.registry.security.CustomPermissionEvaluator.TARGET_TEAM_MEMBER;

/**
 * Composite authorization rules for team membership changes, exposed to method security as {@code @teamMemberAuth}.
 * <p>
 * A team member may be removed by a team OWNER, or by the member themselves (leave team) when they hold any role on
 * the team. The target member is resolved once, with the same lookup the mutation uses, so the authorization check and
 * the delete always act on the same member. Last-owner and personal-team rules are enforced by TeamMemberService.
 */
@Component("teamMemberAuth")
@RequiredArgsConstructor
public class TeamMemberAuthorization {
    private final PermissionEvaluator permissionEvaluator;
    private final MemberService memberService;

    public boolean canRemoveTeamMemberByExternalId(Authentication authentication, String teamName, String externalId) {
        return canRemoveTeamMember(authentication, teamName, () -> memberService.getMemberByExternalId(externalId));
    }

    public boolean canRemoveTeamMemberByExternalAlias(Authentication authentication, String teamName, String externalAlias) {
        return canRemoveTeamMember(authentication, teamName, () -> memberService.getMemberByExternalAlias(externalAlias));
    }

    private boolean canRemoveTeamMember(Authentication authentication, String teamName, Supplier<Member> targetLookup) {
        if (isTeamOwner(authentication, teamName)) {
            return true;
        }
        // membership is checked before the target is resolved, so callers off the team can't probe which members exist
        return isOnTeam(authentication, teamName) && isSelf(authentication, targetLookup);
    }

    private boolean isTeamOwner(Authentication authentication, String teamName) {
        return permissionEvaluator.hasPermission(authentication, teamName, TARGET_TEAM_MEMBER, PERMISSION_DELETE);
    }

    private boolean isOnTeam(Authentication authentication, String teamName) {
        return permissionEvaluator.hasPermission(authentication, teamName, TARGET_TEAM_MEMBER, PERMISSION_ANY_TEAM_ROLE);
    }

    private boolean isSelf(Authentication authentication, Supplier<Member> targetLookup) {
        try {
            Member target = targetLookup.get();
            // any-team-role denies non-user clients, so the principal here is always a user's externalId
            return target.getExternalId().equalsIgnoreCase((String) authentication.getPrincipal());
        } catch (RecordNotFoundException e) {
            return false; // same denial as a known member who is not the caller
        }
    }
}
