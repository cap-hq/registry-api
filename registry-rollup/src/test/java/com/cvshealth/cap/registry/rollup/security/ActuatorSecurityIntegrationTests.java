// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.rollup.security;

import com.cvshealth.cap.registry.rollup.RegistryIntegrationTests;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the actuator security chain in the real filter chain: liveness, readiness and info are public, the
 * aggregate health requires an authenticated caller, and the {@code X-Api-Secret} header satisfies that.
 * <p>
 * The bearer-token path is not covered here: it needs a token from a configured issuer; verify it against a
 * running environment.
 */
class ActuatorSecurityIntegrationTests extends RegistryIntegrationTests {

    @ParameterizedTest(name = "{0} is public")
    @ValueSource(strings = {"/health/liveness", "/health/readiness", "/info"})
    void publicEndpointsAnswerWithoutCredentials(String path) {
        assertThat(statusOf(given(), path)).isEqualTo(200);
    }

    @Test
    void aggregateHealthRejectsAnonymousCallers() {
        assertThat(statusOf(given(), "/health")).isEqualTo(401);
    }

    @Test
    void apiSecretReachesAggregateHealth() {
        // 200 when healthy, 503 when a dependency indicator is down; either way it is not an auth rejection.
        assertThat(statusOf(given().header("X-Api-Secret", "test"), "/health")).isNotIn(401, 403);
    }

    @Test
    void wrongApiSecretIsForbidden() {
        assertThat(statusOf(given().header("X-Api-Secret", "wrong"), "/health")).isEqualTo(403);
    }

    private int statusOf(RequestSpecification request, String path) {
        return request.port(serverPort).when().get("/rollup/actuator" + path).then().extract().statusCode();
    }
}
