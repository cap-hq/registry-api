// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ElevationContextTests {

    private ElevationContext context;

    @BeforeEach
    void setUp() {
        context = new ElevationContext();
    }

    @Test
    void elevationIdForTeam_isEmpty_whenNothingGranted() {
        assertThat(context.elevationIdForTeam(42L, "team-a")).isEmpty();
    }

    @Test
    void grantedByName_isFoundByName_caseInsensitively() {
        context.grant(7L, "Team-A");

        assertThat(context.elevationIdForTeam(null, "team-a")).contains(7L);
        assertThat(context.elevationIdForTeam(null, "TEAM-A")).contains(7L);
    }

    @Test
    void grantedByName_isFound_whenEntryCarriesBothIdAndName() {
        // Production shape: the evaluator marks by #teamName, audit entries carry the team id and name.
        context.grant(7L, "team-a");

        assertThat(context.elevationIdForTeam(42L, "team-a")).contains(7L);
    }

    @Test
    void grantedById_isFoundById_regardlessOfNumberType() {
        context.grant(7L, 42L);

        assertThat(context.elevationIdForTeam(42L, null)).contains(7L);
        assertThat(context.elevationIdForTeam(42, null)).contains(7L);
    }

    @Test
    void idMatch_takesPrecedenceOverNameMatch() {
        context.grant(7L, 42L);
        context.grant(8L, "team-a");

        assertThat(context.elevationIdForTeam(42L, "team-a")).contains(7L);
    }

    @Test
    void otherTeams_areNotTagged() {
        context.grant(7L, "team-a");

        assertThat(context.elevationIdForTeam(43L, "team-b")).isEmpty();
    }

    @Test
    void nullTeam_isIgnored() {
        context.grant(7L, null);

        assertThat(context.elevationIdForTeam(null, "null")).isEmpty();
        assertThat(context.elevationIdForTeam(null, null)).isEmpty();
    }
}
