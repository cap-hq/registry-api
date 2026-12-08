// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.auth.security;

import com.cvshealth.cap.registry.auth.RegistryIntegrationTests;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the actuator security chain in the real filter chain: liveness, readiness and info are reachable without
 * credentials, every other actuator path is rejected with 401 rather than redirected to the login page, and the
 * {@code X-Api-Secret} header (an admin for this service's permission evaluator) reaches the protected paths.
 * <p>
 * The bearer-token path is not covered here: obtaining a token in these tests needs the upstream registry GraphQL
 * stub that {@code CustomPermissionEvaluator} consults, and the api-secret path already exercises the same
 * authorization manager.
 */
@AutoConfigureTestRestTemplate
class ActuatorSecurityIntegrationTests extends RegistryIntegrationTests {

    @Autowired
    private TestRestTemplate testRestTemplate;

    private URI actuator(String path) {
        return URI.create("http://localhost:" + serverPort + "/auth/actuator" + path);
    }

    private ResponseEntity<String> getWithApiSecret(String path, String secret) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Api-Secret", secret);
        return testRestTemplate.exchange(actuator(path), HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    @Test
    void readinessReportsUpWithoutCredentials() {
        ResponseEntity<String> response = testRestTemplate.getForEntity(actuator("/health/readiness"), String.class);

        assertThat(response.getStatusCode().value())
                .as("readiness must answer without credentials; body=%s", response.getBody())
                .isEqualTo(200);
        assertThat(response.getBody()).contains("UP");
    }

    @ParameterizedTest(name = "{0} is public")
    @ValueSource(strings = {"/health/liveness", "/info"})
    void publicEndpointsAnswerWithoutCredentials(String path) {
        ResponseEntity<String> response = testRestTemplate.getForEntity(actuator(path), String.class);

        assertThat(response.getStatusCode().value())
                .as("anonymous request to /actuator%s must not be rejected; body=%s", path, response.getBody())
                .isEqualTo(200);
    }

    @ParameterizedTest(name = "{0} requires authentication")
    @ValueSource(strings = {"/health", "/flyway"})
    void everyOtherActuatorPathRequiresAuthentication(String path) {
        ResponseEntity<String> response = testRestTemplate.getForEntity(actuator(path), String.class);

        assertThat(response.getStatusCode().value())
                .as("anonymous request to /actuator%s must be rejected; body=%s", path, response.getBody())
                .isEqualTo(401);
    }

    @Test
    void infoExposesBuildDetails() {
        ResponseEntity<String> response = testRestTemplate.getForEntity(actuator("/info"), String.class);

        assertThat(response.getBody()).contains("\"build\"").contains("registry-auth");
    }

    @ParameterizedTest(name = "api secret reaches {0}")
    @ValueSource(strings = {"/health", "/flyway"})
    void apiSecretReachesProtectedEndpoints(String path) {
        ResponseEntity<String> response = getWithApiSecret(path, "test");

        assertThat(response.getStatusCode().value())
                .as("X-Api-Secret request to /actuator%s must succeed; body=%s", path, response.getBody())
                .isEqualTo(200);
    }

    @Test
    void wrongApiSecretIsForbidden() {
        assertThat(getWithApiSecret("/flyway", "wrong").getStatusCode().value()).isEqualTo(403);
    }
}
