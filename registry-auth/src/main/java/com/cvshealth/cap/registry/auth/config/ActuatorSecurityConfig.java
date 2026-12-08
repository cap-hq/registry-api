// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.auth.config;

import com.cvshealth.cap.registry.auth.security.AdminPermissionAuthorizationManager;
import com.cvshealth.cap.registry.auth.security.ApiSecretAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

/**
 * Secures the actuator endpoints. Only the liveness and readiness probes and info are public, so the platform and
 * monitoring can call them without credentials. Their paths are built from
 * {@code management.endpoints.web.base-path} (relative to the {@code /auth} context path) so they cannot drift
 * from the actuator configuration. Every other actuator path, including the aggregate {@code /health}
 * and {@code /flyway}, requires an admin, checked with {@code hasPermission(null, 'Admin', 'query')}. This is the
 * admin permission this service evaluates. Its {@code CustomPermissionEvaluator} answers only the {@code Admin}
 * target, so the registry service's {@code AdminTask} check from {@code /api/v1/admin} does not apply here. Callers
 * can present a bearer token or the {@code X-Api-Secret} header, which this service's admin permission accepts.
 */
@Configuration
@RequiredArgsConstructor
public class ActuatorSecurityConfig {

    private static final String ADMIN_TARGET = "Admin";
    private static final String ADMIN_PERMISSION = "query";

    // Resolved per request, not at startup, so this chain never takes part in a bean creation cycle.
    private final ObjectProvider<PermissionEvaluator> permissionEvaluator;

    @Value("${registry-auth.api-secret}")
    private String apiSecret;

    /**
     * Ordered ahead of the GraphQL chains (1 and 2) and the default UI chain (lowest precedence). The
     * matcher is limited to actuator paths, so no other request is affected.
     */
    @Bean
    @Order(0)
    public SecurityFilterChain actuatorSecurityFilterChain(HttpSecurity http, JwtDecoder jwtDecoder,
            @Value("${management.endpoints.web.base-path:/actuator}") String actuatorBasePath) throws Exception {
        http
            .securityMatcher(EndpointRequest.toAnyEndpoint())
            // Stateless and header-credential only: there is no cookie session for CSRF to protect.
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(authorize -> authorize
                .requestMatchers(HttpMethod.GET, publicPaths(actuatorBasePath)).permitAll()
                .anyRequest().access(AdminPermissionAuthorizationManager.of(
                        permissionEvaluator::getObject, ADMIN_TARGET, ADMIN_PERMISSION)))
            .oauth2ResourceServer(resourceServer -> resourceServer.jwt(jwt -> jwt.decoder(jwtDecoder)));

        http.addFilterBefore(new ApiSecretAuthenticationFilter(apiSecret), BasicAuthenticationFilter.class);
        return http.build();
    }

    static String[] publicPaths(String actuatorBasePath) {
        return new String[] {
                actuatorBasePath + "/health/liveness",
                actuatorBasePath + "/health/readiness",
                actuatorBasePath + "/info"
        };
    }
}
