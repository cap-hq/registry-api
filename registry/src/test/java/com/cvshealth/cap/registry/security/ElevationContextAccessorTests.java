// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ElevationContextAccessorTests {

    @Mock
    private ObjectProvider<ElevationContext> provider;

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void current_isEmpty_andProviderUntouched_whenNoRequestIsBound() {
        ElevationContextAccessor accessor = new ElevationContextAccessor(provider);

        assertThat(accessor.current()).isEmpty();
        verify(provider, never()).getIfAvailable();
    }

    @Test
    void mark_isNoOp_whenNoRequestIsBound() {
        ElevationContextAccessor accessor = new ElevationContextAccessor(provider);

        accessor.mark(7L, "team-a");

        verify(provider, never()).getIfAvailable();
    }

    @Test
    void mark_recordsGrantOnRequestContext_whenRequestIsBound() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        ElevationContext context = new ElevationContext();
        when(provider.getIfAvailable()).thenReturn(context);
        ElevationContextAccessor accessor = new ElevationContextAccessor(provider);

        accessor.mark(7L, "team-a");

        assertThat(accessor.current()).containsSame(context);
        assertThat(context.elevationIdForTeam(null, "team-a")).contains(7L);
    }
}
