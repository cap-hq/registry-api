// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.repository;

import com.cvshealth.cap.registry.persistent.AdminElevationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface AdminElevationRepository extends JpaRepository<AdminElevationEntity, Long>,
        JpaSpecificationExecutor<AdminElevationEntity> {

    /**
     * Returns the most-recent active elevation for the given member externalId: {@code end_ts} is in the
     * future (not yet expired) and {@code ended_early_ts} is null (not manually ended). The match on
     * {@code member_external_id} is exact (it comes from the token) so the {@code (member_external_id, end_ts)} index is used.
     */
    Optional<AdminElevationEntity> findFirstByMemberExternalIdAndEndTsAfterAndEndedEarlyTsIsNullOrderByEndTsDesc(
            String externalId, Instant now);

    /** The active elevation for {@code externalId} at {@code now}, or empty (expired and ended-early rows excluded). */
    default Optional<AdminElevationEntity> findActive(String externalId, Instant now) {
        return findFirstByMemberExternalIdAndEndTsAfterAndEndedEarlyTsIsNullOrderByEndTsDesc(externalId, now);
    }

    /**
     * Takes a transaction-scoped Postgres advisory lock on the given key (released at commit or rollback).
     * Serialises concurrent elevation requests for the same user. The result is cast to text because
     * {@code pg_advisory_xact_lock} returns {@code void}.
     *
     * <p>Requires an active transaction ({@code MANDATORY}): outside one the query would run in autocommit and
     * release the lock immediately, silently serialising nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(value = "select cast(pg_advisory_xact_lock(hashtext(:key)) as text)", nativeQuery = true)
    String lockForKey(@Param("key") String key);
}
