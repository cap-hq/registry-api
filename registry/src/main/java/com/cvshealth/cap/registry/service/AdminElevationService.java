// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.service;

import com.cvshealth.cap.registry.config.AdminElevationConfig;
import com.cvshealth.cap.registry.model.AdminElevation;
import com.cvshealth.cap.registry.model.AdminElevationRecord;
import com.cvshealth.cap.registry.model.AdminElevationSearchRequest;
import com.cvshealth.cap.registry.model.Member;
import com.cvshealth.cap.registry.model.PaginatedAdminElevationResponse;
import com.cvshealth.cap.registry.model.PaginationInput;
import com.cvshealth.cap.registry.model.audit.AuditAction;
import com.cvshealth.cap.registry.model.audit.AuditEntity;
import com.cvshealth.cap.registry.model.audit.AuditEntityType;
import com.cvshealth.cap.registry.model.audit.AuditEntry;
import com.cvshealth.cap.registry.model.audit.AuditEntryHelper;
import com.cvshealth.cap.registry.model.exception.ApiException;
import com.cvshealth.cap.registry.model.exception.BadRequestException;
import com.cvshealth.cap.registry.model.exception.ExceptionReason;
import com.cvshealth.cap.registry.persistent.AdminElevationEntity;
import com.cvshealth.cap.registry.persistent.base.SecurityHelper;
import com.cvshealth.cap.registry.repository.AdminElevationRepository;
import com.cvshealth.cap.registry.repository.specification.AdminElevationSpecification;
import com.cvshealth.cap.registry.security.AdminAuthorizationService;
import com.cvshealth.cap.registry.service.audit.AuditService;
import com.cvshealth.cap.registry.service.audit.ChangeEventUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminElevationService {

    private final AdminElevationRepository adminElevationRepository;
    private final AdminAuthorizationService adminAuthorizationService;
    private final RegistryService registryService;
    private final AuditService auditService;
    private final AdminElevationConfig elevationConfig;

    /**
     * Requests a new admin elevation for the current user.
     *
     * <ul>
     *   <li>Machine clients (non-user JWTs) are rejected with 403 ({@code ADMIN_ELEVATION_MACHINE_CLIENT_DENIED}).
     *   <li>The caller must be an OWNER or MEMBER of a team in {@code app.admin.authorized-teams}, otherwise 403
     *       ({@code NOT_IN_ADMIN_AUTHORIZED_TEAMS_LIST}).
     *   <li>The reason must be non-blank and at most {@code app.admin.elevation.reason-max-length} characters (400).
     *   <li>If an active elevation already exists it is returned unchanged (no extension). Concurrent requests
     *       by the same user are serialised with a transaction-scoped advisory lock, so at most one active
     *       elevation exists per user.
     * </ul>
     */
    @Transactional
    public AdminElevation requestElevation(String reason) {
        // 1. Reject machine clients
        if (SecurityHelper.isNonUserJwt()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "admin-elevation-machine",
                    ExceptionReason.ADMIN_ELEVATION_MACHINE_CLIENT_DENIED,
                    ExceptionReason.ADMIN_ELEVATION_MACHINE_CLIENT_DENIED.label);
        }

        // 2. Require admin
        if (!adminAuthorizationService.isCurrentCallerAdmin()) {
            String who = SecurityHelper.getCurrentUserExternalIdOrClientId();
            throw new ApiException(HttpStatus.FORBIDDEN, "admin-elevation-not-admin",
                    ExceptionReason.NOT_IN_ADMIN_AUTHORIZED_TEAMS_LIST,
                    String.format(ExceptionReason.NOT_IN_ADMIN_AUTHORIZED_TEAMS_LIST.label, who));
        }

        // 3. Validate reason
        String trimmedReason = reason != null ? reason.trim() : "";
        if (trimmedReason.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "admin-elevation-reason-blank",
                    ExceptionReason.ADMIN_ELEVATION_REASON_REQUIRED,
                    ExceptionReason.ADMIN_ELEVATION_REASON_REQUIRED.label);
        }
        int maxLength = elevationConfig.getReasonMaxLength();
        if (trimmedReason.length() > maxLength) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "admin-elevation-reason-length",
                    ExceptionReason.ADMIN_ELEVATION_REASON_TOO_LONG,
                    String.format(ExceptionReason.ADMIN_ELEVATION_REASON_TOO_LONG.label, maxLength));
        }

        // 4. Serialise concurrent requests for this user, then return the existing active elevation if present
        String externalId = SecurityHelper.getCurrentUserExternalIdOrClientId();
        adminElevationRepository.lockForKey(lockKey(externalId));
        Optional<AdminElevationEntity> existing = findActive(externalId);
        if (existing.isPresent()) {
            log.info("Admin elevation already active for user={} elevationId={}", externalId, existing.get().getId());
            return toModel(existing.get());
        }

        // 5. Create new elevation
        Member member = registryService.getMemberByExternalId(externalId);
        Instant now = Instant.now();
        AdminElevationEntity entity = AdminElevationEntity.builder()
                .memberExternalId(externalId)
                .memberId(member.getId())
                .memberName(member.getExternalAlias())
                .memberEmail(member.getEmail())
                .reason(trimmedReason)
                .startTs(now)
                .endTs(now.plus(elevationConfig.getDurationMinutes(), ChronoUnit.MINUTES))
                .build();
        entity = adminElevationRepository.save(entity);

        // 6. Audit (the free-text reason and contact details stay in the table only; logs, audit messages and
        //    change events carry the ID; see auditSnapshot)
        log.info("Admin elevation created: user={} elevationId={} endTs={}",
                externalId, entity.getId(), entity.getEndTs());
        auditService.publish(elevationAuditEntry(AuditAction.ELEVATE, entity),
                ChangeEventUtil.toChangeEventDetailsFromMaps(null, auditSnapshot(entity), null));

        return toModel(entity);
    }

    /**
     * Returns the active elevation for the current user, or empty if none. Machine clients (non-user JWTs)
     * never have one, so they always get empty. Looks up by externalId; expired and manually-ended
     * elevations are excluded.
     */
    public Optional<AdminElevation> getActiveElevation() {
        if (SecurityHelper.isNonUserJwt()) {
            return Optional.empty();
        }
        return findActive(SecurityHelper.getCurrentUserExternalIdOrClientId()).map(this::toModel);
    }

    /**
     * Ends the current user's active elevation immediately (before natural expiry).
     * Returns {@code true} when an elevation was ended, {@code false} when nothing was active or the caller
     * is a machine client. Never throws for those cases. Takes the same per-user advisory lock as
     * {@link #requestElevation}, so concurrent calls end (and audit) an elevation only once.
     */
    @Transactional
    public boolean endElevation() {
        if (SecurityHelper.isNonUserJwt()) {
            return false;
        }
        String externalId = SecurityHelper.getCurrentUserExternalIdOrClientId();
        adminElevationRepository.lockForKey(lockKey(externalId));
        Optional<AdminElevationEntity> active = findActive(externalId);
        if (active.isEmpty()) {
            return false;
        }
        AdminElevationEntity entity = active.get();
        entity.setEndedEarlyTs(Instant.now());
        adminElevationRepository.save(entity);

        log.info("Admin elevation ended early: user={} elevationId={}", externalId, entity.getId());
        auditService.publish(elevationAuditEntry(AuditAction.END_ELEVATION, entity),
                ChangeEventUtil.toChangeEventDetailsFromMaps(null, auditSnapshot(entity), null));

        return true;
    }

    /**
     * Admin search over every elevation, newest {@code startTs} first. Filters are optional and combine with AND
     * (see {@link AdminElevationSearchRequest}); the date range is half-open, {@code [startedFrom, startedTo)}.
     * Authorization is the resolver's job ({@code AdminTask}/{@code run}); this method does not check it.
     */
    @Transactional(readOnly = true)
    public PaginatedAdminElevationResponse searchElevations(PaginationInput paginationInput,
                                                            AdminElevationSearchRequest request) {
        if (request != null && request.getStartedFrom() != null && request.getStartedTo() != null
                && !request.getStartedFrom().isBefore(request.getStartedTo())) {
            throw new BadRequestException(ExceptionReason.ADMIN_ELEVATION_SEARCH_INVALID_RANGE);
        }
        Pageable pageable = PageRequest.of(paginationInput.getPageNumber() - 1, paginationInput.getPageSize(),
                Sort.by(Sort.Order.desc("startTs"), Sort.Order.desc("id")));
        Page<AdminElevationEntity> page = adminElevationRepository.findAll(
                AdminElevationSpecification.filterBy(request), pageable);
        return PaginatedAdminElevationResponse.builder()
                .pageNumber(paginationInput.getPageNumber())
                .pageSize(paginationInput.getPageSize())
                .adminElevations(page.getContent().stream().map(AdminElevationService::toRecord).toList())
                .totalRecordCount(page.getTotalElements())
                .totalPageCount(page.getTotalPages())
                .build();
    }

    private AuditEntry elevationAuditEntry(AuditAction action, AdminElevationEntity entity) {
        return AuditEntry.builder()
                .actor(AuditEntryHelper.currentUser())
                .actionType(action)
                .subjectEntity(AuditEntity.of(entity.getId(), "#" + entity.getId(), AuditEntityType.ADMIN_ELEVATION))
                .build();
    }

    /**
     * Change-event payload for an elevation. Deliberately an allowlist rather than
     * {@link ChangeEventUtil#snapshot}: change events are queryable through {@code getChangeEvents}, so the
     * free-text {@code reason}, {@code memberEmail} and {@code memberName} must stay in {@code admin_elevation}.
     */
    static Map<String, Object> auditSnapshot(AdminElevationEntity entity) {
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("id", entity.getId());
        snapshot.put("memberId", entity.getMemberId());
        snapshot.put("memberExternalId", entity.getMemberExternalId());
        snapshot.put("startTs", entity.getStartTs());
        snapshot.put("endTs", entity.getEndTs());
        if (entity.getEndedEarlyTs() != null) {
            snapshot.put("endedEarlyTs", entity.getEndedEarlyTs());
        }
        return snapshot;
    }

    private static String lockKey(String externalId) {
        return "admin-elevation:" + externalId;
    }

    private Optional<AdminElevationEntity> findActive(String externalId) {
        return adminElevationRepository.findActive(externalId, Instant.now());
    }

    private AdminElevation toModel(AdminElevationEntity entity) {
        return AdminElevation.builder()
                .id(entity.getId())
                .reason(entity.getReason())
                .startTs(entity.getStartTs())
                .endTs(entity.getEndTs())
                .build();
    }

    private static AdminElevationRecord toRecord(AdminElevationEntity entity) {
        return AdminElevationRecord.builder()
                .id(entity.getId())
                .memberId(entity.getMemberId())
                .memberExternalId(entity.getMemberExternalId())
                .memberEmail(entity.getMemberEmail())
                .memberName(entity.getMemberName())
                .reason(entity.getReason())
                .startTs(entity.getStartTs())
                .endTs(entity.getEndTs())
                .endedEarlyTs(entity.getEndedEarlyTs())
                .build();
    }
}
