// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/** Pins the fail-fast binding of {@code app.admin.elevation.*}: out-of-range values must stop startup. */
class AdminElevationConfigTests {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AdminElevationConfig.class)
    static class BindingConfig {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(BindingConfig.class);

    @Test
    void defaults_areThirtyMinutesAndTwoHundredChars() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            AdminElevationConfig config = ctx.getBean(AdminElevationConfig.class);
            assertThat(config.getDurationMinutes()).isEqualTo(30);
            assertThat(config.getReasonMaxLength()).isEqualTo(200);
        });
    }

    @Test
    void boundaryValues_bind() {
        runner.withPropertyValues(
                        "app.admin.elevation.duration-minutes=480",
                        "app.admin.elevation.reason-max-length=500")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(AdminElevationConfig.class).getDurationMinutes()).isEqualTo(480);
                });
    }

    @Test
    void durationBelowMinimum_failsStartup() {
        runner.withPropertyValues("app.admin.elevation.duration-minutes=0")
                .run(AdminElevationConfigTests::assertRejectedByValidation);
    }

    @Test
    void durationAboveMaximum_failsStartup() {
        runner.withPropertyValues("app.admin.elevation.duration-minutes=481")
                .run(AdminElevationConfigTests::assertRejectedByValidation);
    }

    @Test
    void reasonMaxLengthAboveDatabaseCeiling_failsStartup() {
        runner.withPropertyValues("app.admin.elevation.reason-max-length=501")
                .run(AdminElevationConfigTests::assertRejectedByValidation);
    }

    private static void assertRejectedByValidation(AssertableApplicationContext ctx) {
        assertThat(ctx).hasFailed();
        assertThat(ctx.getStartupFailure()).hasRootCauseInstanceOf(BindValidationException.class);
    }
}
