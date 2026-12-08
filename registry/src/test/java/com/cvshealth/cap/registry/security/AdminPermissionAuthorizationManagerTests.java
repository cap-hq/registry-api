// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminPermissionAuthorizationManagerTests {

    @Mock
    private PermissionEvaluator permissionEvaluator;

    private AuthorizationManager<RequestAuthorizationContext> manager() {
        return AdminPermissionAuthorizationManager.of(() -> permissionEvaluator, "AdminTask", "run");
    }

    private boolean granted(Authentication authentication) {
        return manager().authorize(() -> authentication, null).isGranted();
    }

    @Test
    void grantsWhenEvaluatorAllowsAuthenticatedCaller() {
        Authentication admin = new TestingAuthenticationToken("admin", "n/a", "ROLE_USER");
        when(permissionEvaluator.hasPermission(eq(admin), any(), eq("AdminTask"), eq("run"))).thenReturn(true);

        assertThat(granted(admin)).isTrue();
    }

    @Test
    void deniesWhenEvaluatorRefusesAuthenticatedCaller() {
        Authentication member = new TestingAuthenticationToken("member", "n/a", "ROLE_USER");
        when(permissionEvaluator.hasPermission(eq(member), any(), eq("AdminTask"), eq("run"))).thenReturn(false);

        assertThat(granted(member)).isFalse();
    }

    @Test
    void deniesAnonymousCallerWithoutConsultingEvaluator() {
        Authentication anonymous = new AnonymousAuthenticationToken(
                "key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));

        assertThat(granted(anonymous)).isFalse();
        verify(permissionEvaluator, never()).hasPermission(any(), any(), any(), any());
    }

    @Test
    void deniesMissingAuthentication() {
        assertThat(granted(null)).isFalse();
        verify(permissionEvaluator, never()).hasPermission(any(), any(), any(), any());
    }

    @Test
    void deniesUnauthenticatedToken() {
        Authentication unauthenticated = new TestingAuthenticationToken("user", "n/a");
        unauthenticated.setAuthenticated(false);

        assertThat(granted(unauthenticated)).isFalse();
        verify(permissionEvaluator, never()).hasPermission(any(), any(), any(), any());
    }

    @Test
    void deniesWhenEvaluatorThrowsInsteadOfPropagating() {
        Authentication member = new TestingAuthenticationToken("member", "n/a", "ROLE_USER");
        when(permissionEvaluator.hasPermission(eq(member), any(), eq("AdminTask"), eq("run")))
                .thenThrow(new IllegalStateException("not in admin teams"));

        assertThat(granted(member)).isFalse();
    }

    @Test
    void passesNullTargetLikeTheControllerPreAuthorize() {
        Authentication admin = new TestingAuthenticationToken("admin", "n/a", "ROLE_USER");
        PermissionEvaluator evaluator = mock(PermissionEvaluator.class);
        when(evaluator.hasPermission(eq(admin), eq(null), eq("AdminTask"), eq("run"))).thenReturn(true);

        boolean granted = AdminPermissionAuthorizationManager
                .of(() -> evaluator, "AdminTask", "run").authorize(() -> admin, null).isGranted();

        assertThat(granted).isTrue();
    }
}
