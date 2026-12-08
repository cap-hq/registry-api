// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.security;

import com.cvshealth.cap.registry.RegistryIntegrationTests;
import com.cvshealth.cap.registry.model.Member;
import com.cvshealth.cap.registry.persistent.TeamEntity;
import com.cvshealth.cap.registry.persistent.TeamMemberEntity;
import com.cvshealth.cap.registry.persistent.TeamMemberId;
import com.cvshealth.cap.registry.model.TeamMemberRole;
import com.cvshealth.cap.registry.model.TeamType;
import com.cvshealth.cap.registry.repository.TeamMemberRepository;
import com.cvshealth.cap.registry.repository.TeamRepository;
import com.cvshealth.cap.registry.service.RegistryService;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.Date;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the actuator security chain in the real filter chain: liveness, readiness and info are public, while
 * every other actuator path requires an admin JWT. Tokens are signed here and verified against a WireMock JWKS
 * endpoint registered as the test profile's JWT issuer (see {@code application-test.yaml}). The admin team is
 * private to this class so no other test's data can grant or revoke admin here.
 */
@TestPropertySource(properties = "app.admin.authorized-teams=" + ActuatorSecurityIntegrationTests.ADMIN_TEAM)
class ActuatorSecurityIntegrationTests extends RegistryIntegrationTests {

    static final String ADMIN_TEAM = "ActuatorAdmins";

    private static final String ISSUER = "http://localhost:8784";
    private static final String ADMIN_EXTERNAL_ID = "00000000-0000-0000-0000-000000000001";
    private static final String NON_ADMIN_EXTERNAL_ID = "00000000-0000-0000-0000-000000000002";

    @Autowired
    private RegistryService registryService;
    @Autowired
    private TeamRepository teamRepository;
    @Autowired
    private TeamMemberRepository teamMemberRepository;

    private TeamEntity adminTeam;
    private TeamMemberEntity adminMembership;

    // One key for the whole class: the shared Spring context's JwtDecoder caches the JWK set it first fetches.
    private static WireMockServer jwksServer;
    private static RSAKey signingKey;

    @BeforeAll
    static void startJwks() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
        jwksServer = new WireMockServer(options().port(8784));
        jwksServer.start();
        jwksServer.stubFor(get("/jwks").willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody(new JWKSet(signingKey.toPublicJWK()).toString())));
    }

    @AfterAll
    static void stopJwks() {
        jwksServer.stop();
    }

    @BeforeEach
    void setUp() {
        // ADMIN_EXTERNAL_ID owns the team on the app.admin.authorized-teams list; NON_ADMIN_EXTERNAL_ID does not.
        adminTeam = teamRepository.save(TeamEntity.builder()
                .name(ADMIN_TEAM)
                .nameNormalized(normalizeName(ADMIN_TEAM))
                .type(TeamType.SHARED)
                .build());
        Member admin = registryService.getMemberByExternalId(ADMIN_EXTERNAL_ID);
        adminMembership = teamMemberRepository.save(TeamMemberEntity.builder()
                .role(TeamMemberRole.OWNER)
                .id(TeamMemberId.builder().teamId(adminTeam.getId()).memberId(admin.getId()).build())
                .build());
        registryService.getMemberByExternalId(NON_ADMIN_EXTERNAL_ID);
    }

    @AfterEach
    void tearDown() {
        teamMemberRepository.delete(adminMembership);
        teamRepository.delete(adminTeam);
    }

    @ParameterizedTest(name = "{0} is public")
    @ValueSource(strings = {"/health/liveness", "/health/readiness", "/info"})
    void publicEndpointsAnswerWithoutCredentials(String path) {
        assertThat(statusOf(given(), path)).isEqualTo(200);
    }

    @ParameterizedTest(name = "{0} requires authentication")
    @ValueSource(strings = {"/health", "/flyway"})
    void everyOtherActuatorPathRejectsAnonymousCallers(String path) {
        assertThat(statusOf(given(), path)).isEqualTo(401);
    }

    @Test
    void apiSecretIsNotAcceptedOnActuatorPaths() {
        assertThat(statusOf(given().header("X-Api-Secret", "test"), "/flyway")).isEqualTo(401);
    }

    @Test
    void nonAdminJwtIsForbidden() throws Exception {
        Response response = call(bearer(NON_ADMIN_EXTERNAL_ID), "/flyway");

        assertThat(response.statusCode()).as(rejection(response)).isEqualTo(403);
    }

    @Test
    void adminJwtReachesFlyway() throws Exception {
        Response response = call(bearer(ADMIN_EXTERNAL_ID), "/flyway");

        assertThat(response.statusCode()).as(rejection(response)).isEqualTo(200);
        assertThat(response.body().asString()).contains("flyway");
    }

    @Test
    void adminJwtReachesAggregateHealth() throws Exception {
        // 200 when healthy, 503 when a dependency indicator is down; either way it is not an auth rejection.
        Response response = call(bearer(ADMIN_EXTERNAL_ID), "/health");

        assertThat(response.statusCode()).as(rejection(response)).isNotIn(401, 403);
    }

    private int statusOf(RequestSpecification request, String path) {
        return call(request, path).statusCode();
    }

    private Response call(RequestSpecification request, String path) {
        return request.port(serverPort).when().get("/api/actuator" + path).then().extract().response();
    }

    private static String rejection(Response response) {
        return "WWW-Authenticate=%s body=%s".formatted(response.header("WWW-Authenticate"), response.body().asString());
    }

    private RequestSpecification bearer(String externalId) throws Exception {
        long now = System.currentTimeMillis();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .subject(externalId)
                .claim("externalId", externalId)
                .claim("email", externalId + "@example.com")
                .claim("name", "Actuator Test")
                .issueTime(new Date(now))
                .expirationTime(new Date(now + 60_000))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(signingKey));
        return given().header("Authorization", "Bearer " + jwt.serialize());
    }
}
