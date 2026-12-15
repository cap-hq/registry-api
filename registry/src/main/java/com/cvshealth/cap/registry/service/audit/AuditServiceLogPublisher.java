// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.service.audit;

import com.cvshealth.cap.registry.config.DatabaseAuditConfig;
import com.cvshealth.cap.registry.model.audit.*;
import com.cvshealth.cap.registry.security.ElevationContext;
import com.cvshealth.cap.registry.security.ElevationContextAccessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.text.StringSubstitutor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static com.cvshealth.cap.registry.service.audit.ChangeEventUtil.*;

@Component
@RequiredArgsConstructor
@Slf4j
public class AuditServiceLogPublisher implements AuditService {
    private static final String LOG_TEMPLATE = "[AUDIT] ${actor} ${action} ${subjectEntity}";
    private static final String LOG_TEMPLATE_TARGET_ENTITY = "[AUDIT] ${actor} ${action} ${subjectEntity} ${targetAction} ${targetEntity}";
    private static final String LOG_TEMPLATE_SOURCE_TARGET_ENTITY = "[AUDIT] ${actor} ${action} for ${subjectEntity} from ${sourceEntity} to ${targetEntity}";
    private static final String ENTITY_LOG_TEMPLATE = "%s %s (%s)";
    /** Change-event context key set on entries written through the admin override; read by the UI and consumers. */
    static final String CONTEXT_PERFORMED_AS_ADMIN = "performedAsAdmin";

    private final DatabaseAuditConfig databaseAuditConfig;
    private final ChangeEventService changeEventService;
    private final ElevationContextAccessor elevationContextAccessor;

    @Override
    public void publish(AuditEntry auditEntry, ChangeEventDetails changeEventDetails) {
        log.info(buildLogEntry(auditEntry));

        if (databaseAuditConfig.isEnabled()) {
            publishToAuditLog(auditEntry, changeEventDetails);
        }
    }

    void publishToAuditLog(AuditEntry auditEntry, ChangeEventDetails changeEventDetails) {
        if (changeEventDetails == null) {
            return;
        }
        if (databaseAuditConfig.isDeltasOnly() || databaseAuditConfig.isExcludeMetadata()) {
            changeEventDetails = reduce(changeEventDetails, databaseAuditConfig.isDeltasOnly(), databaseAuditConfig.isExcludeMetadata());
        }

        // Tag changes made through the admin override on the team this entry concerns.
        Long elevationId = elevationIdFor(auditEntry).orElse(null);
        if (elevationId != null) {
            Map<String, Object> enrichedContext = new HashMap<>();
            if (changeEventDetails.getContext() != null) {
                enrichedContext.putAll(changeEventDetails.getContext());
            }
            enrichedContext.put(CONTEXT_PERFORMED_AS_ADMIN, true);
            changeEventDetails = changeEventDetails.toBuilder().context(enrichedContext).build();
        }

        ChangeEventType changeEventType = toChangeEventType(auditEntry);
        if (changeEventType != null) {
            changeEventService.saveChangeEvent(ChangeEventView.builder()
                    .entityId(toChangeEntityId(auditEntry))
                    .eventType(changeEventType)
                    .eventAction(toChangeEventAction(auditEntry))
                    .changes(changeEventDetails)
                    .elevationId(elevationId)
                    .build());
        }
    }

    String buildLogEntry(AuditEntry auditEntry) {
        Map<String, Object> params = new HashMap<>();
        params.put("actor", actor(auditEntry.getActor(), elevationIdFor(auditEntry).orElse(null)));
        params.put("action", auditEntry.getActionType().getCompletedAction());
        params.put("subjectEntity", entity(auditEntry.getSubjectEntity()));

        String template = LOG_TEMPLATE;
        if (auditEntry.getSourceEntity() != null && auditEntry.getTargetEntity() != null) {
            template = LOG_TEMPLATE_SOURCE_TARGET_ENTITY;
            params.put("sourceEntity", entity(auditEntry.getSourceEntity()));
            params.put("targetEntity", entity(auditEntry.getTargetEntity()));
        } else if (auditEntry.getTargetEntity() != null) {
            template = LOG_TEMPLATE_TARGET_ENTITY;
            params.put("targetEntity", entity(auditEntry.getTargetEntity()));
            switch (auditEntry.getActionType()) {
                case ADD_TO -> params.put("targetAction", "to");
                case REMOVE_FROM -> params.put("targetAction", "from");
                case UPDATE, UPDATE_ON -> params.put("targetAction", "on");
                default -> throw new IllegalStateException("Unexpected value: " + auditEntry.getActionType());
            }
        }
        return StringSubstitutor.replace(template, params, "${", "}");
    }

    /**
     * The elevation that granted the admin override on the team this entry targets, if any. Only entries whose
     * target entity is a team (team-member changes) can be tagged; everything else in the request is left alone.
     */
    private Optional<Long> elevationIdFor(AuditEntry auditEntry) {
        AuditEntity target = auditEntry.getTargetEntity();
        if (target == null || target.getEntityType() != AuditEntityType.TEAM) {
            return Optional.empty();
        }
        return elevationContextAccessor.current()
                .flatMap((ElevationContext ctx) -> ctx.elevationIdForTeam(target.getId(), target.getName()));
    }

    String actor(AuditActor actor) {
        return actor(actor, null);
    }

    String actor(AuditActor actor, Long elevationId) {
        if (elevationId != null) {
            // "admin (elevated #<id>) user <name> (<externalId>)"
            String prefix = "admin (elevated #" + elevationId + ") ";
            return prefix + actor(actor, null);
        }
        if (actor.getId() == null) {
            return "user " + actor.getName();
        }
        return String.format(ENTITY_LOG_TEMPLATE, "user", actor.getName(), actor.getId());
    }

    String entity(AuditEntity entity) {
        return String.format(ENTITY_LOG_TEMPLATE, entity.getEntityType().getDisplayName(), entity.getName(),
                entity.getDisplayId() != null ? entity.getDisplayId() : entity.getId());
    }
}
