// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.persistent;

import com.cvshealth.cap.registry.persistent.base.IDUpdatableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.time.Instant;

@Entity
@NoArgsConstructor
@AllArgsConstructor
@Data
@SuperBuilder
@Table(name = "admin_elevation")
public class AdminElevationEntity extends IDUpdatableEntity {

    // Everything except ended_early_ts is fixed at request time: updatable = false keeps an elevation from
    // being extended or re-justified after the fact, whatever code path saves the entity.

    @Column(name = "member_id", nullable = false, updatable = false)
    private Long memberId;

    @Column(name = "member_external_id", nullable = false, updatable = false)
    private String memberExternalId;

    @ToString.Exclude
    @Column(name = "member_email", updatable = false)
    private String memberEmail;

    @Column(name = "member_name", updatable = false)
    private String memberName;

    /** Free-text justification; stays in this table only (never logged or put in change events). */
    @ToString.Exclude
    @Column(name = "reason", nullable = false, updatable = false)
    private String reason;

    @Column(name = "start_ts", nullable = false, updatable = false)
    private Instant startTs;

    /** Fixed at request time; an elevation is never extended. */
    @Column(name = "end_ts", nullable = false, updatable = false)
    private Instant endTs;

    /** The only column changed after insert (by {@code AdminElevationService.endElevation}). */
    @Column(name = "ended_early_ts")
    private Instant endedEarlyTs;
}
