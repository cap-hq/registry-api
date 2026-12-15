// SPDX-FileCopyrightText: © 2026 CVS Health and/or one of its affiliates.
// SPDX-License-Identifier: Apache-2.0

package com.cvshealth.cap.registry.repository.specification;

import com.cvshealth.cap.registry.model.AdminElevationSearchRequest;
import com.cvshealth.cap.registry.persistent.AdminElevationEntity;
import jakarta.persistence.criteria.Predicate;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

public final class AdminElevationSpecification {

    private AdminElevationSpecification() {
    }

    /** ANDs together whichever filters are set; a null or empty request matches every elevation. */
    public static Specification<AdminElevationEntity> filterBy(AdminElevationSearchRequest request) {
        return (root, criteriaQuery, criteriaBuilder) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (request != null) {
                if (StringUtils.isNotBlank(request.getMemberExternalId())) {
                    predicates.add(criteriaBuilder.equal(root.get("memberExternalId"),
                            request.getMemberExternalId().trim()));
                }
                if (request.getStartedFrom() != null) {
                    predicates.add(criteriaBuilder.greaterThanOrEqualTo(root.get("startTs"), request.getStartedFrom()));
                }
                if (request.getStartedTo() != null) {
                    predicates.add(criteriaBuilder.lessThan(root.get("startTs"), request.getStartedTo()));
                }
            }
            return predicates.isEmpty() ? null : criteriaBuilder.and(predicates.toArray(new Predicate[0]));
        };
    }
}
