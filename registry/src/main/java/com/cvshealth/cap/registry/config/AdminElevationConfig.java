// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Component
@ConfigurationProperties("app.admin.elevation")
@Validated
@Getter
@Setter
public class AdminElevationConfig {

    /** How long an admin elevation stays active, in minutes (1 to 480). Default: 30. */
    @Min(1)
    @Max(480)
    private int durationMinutes = 30;

    /**
     * Maximum length of the elevation reason (1 to 500). Default: 200. The database CHECK constraint
     * caps the column at 500 regardless of this value.
     */
    @Min(1)
    @Max(500)
    private int reasonMaxLength = 200;
}
