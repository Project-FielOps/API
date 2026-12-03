package com.fieldops.review.application;

import com.fieldops.audit.application.AuditService;
import com.fieldops.inspection.application.InspectionService;
import com.fieldops.inspection.domain.Inspection;
import com.fieldops.inspection.domain.InspectionItemSnapshot;
import com.fieldops.inspection.domain.InspectionResponse;
import com.fieldops.inspection.repository.InspectionItemSnapshotRepository;
import com.fieldops.inspection.repository.InspectionResponseRepository;
import com.fieldops.review.domain.NonConformity;
import com.fieldops.review.domain.NonConformitySeverity;
import com.fieldops.review.domain.NonConformityStatus;
import com.fieldops.review.dto.CreateNonConformityRequest;
import com.fieldops.review.dto.UpdateNonConformityRequest;
import com.fieldops.review.repository.NonConformityRepository;
import com.fieldops.shared.exception.BusinessRuleException;
import com.fieldops.shared.exception.NotFoundException;
import com.fieldops.user.domain.User;
import com.fieldops.user.domain.Role;
import com.fieldops.shared.exception.ForbiddenOperationException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class NonConformityService {

    private final NonConformityRepository nonConformityRepository;
    private final InspectionItemSnapshotRepository snapshotRepository;
    private final InspectionResponseRepository responseRepository;
    private final InspectionService inspectionService;
    private final AuditService auditService;

    public NonConformity create(UUID inspectionId, CreateNonConformityRequest request, User actor) {
        return create(inspectionId, request, actor, null);
    }

    /**
     * Criação vinda do aparelho. O {@code clientOperationId} torna a operação idempotente: o
     * reenvio devolve a NC já criada. Offline o aparelho ainda não conhece o id da resposta,
     * então a NC é ligada à resposta do item informado quando ela já existe no servidor.
     */
    public NonConformity create(UUID inspectionId, CreateNonConformityRequest request, User actor, UUID clientOperationId) {
        if (clientOperationId != null) {
            var existing = nonConformityRepository.findByCreatedByIdAndClientOperationId(actor.getId(), clientOperationId);
            if (existing.isPresent()) {
                if (!existing.get().getInspection().getId().equals(inspectionId)) {
                    throw new BusinessRuleException("OPERATION_ID_REUSED", "operationId already used for another inspection");
                }
                return existing.get();
            }
        }
        Inspection inspection = inspectionService.getById(inspectionId);
        inspectionService.requireReadAccess(inspection, actor);
        if (inspection.getStatus() == com.fieldops.inspection.domain.InspectionStatus.APPROVED
                || inspection.getStatus() == com.fieldops.inspection.domain.InspectionStatus.CANCELED) {
            throw new BusinessRuleException("INSPECTION_LOCKED", "Non-conformities cannot be changed in the current inspection state");
        }
        if (request.severity() == com.fieldops.review.domain.NonConformitySeverity.CRITICAL
                && (request.description() == null || request.description().isBlank())) {
            throw new BusinessRuleException("DESCRIPTION_REQUIRED", "Critical non-conformities require a description");
        }
        InspectionItemSnapshot item = null;
        if (request.inspectionItemId() != null) {
            item = snapshotRepository.findById(request.inspectionItemId())
                    .orElseThrow(() -> NotFoundException.of("InspectionItemSnapshot", request.inspectionItemId()));
            if (!item.getInspection().getId().equals(inspectionId)) {
                throw new BusinessRuleException("ITEM_INSPECTION_MISMATCH", "The item does not belong to this inspection");
            }
        }
        InspectionResponse response = null;
        if (request.responseId() != null) {
            response = responseRepository.findById(request.responseId())
                    .orElseThrow(() -> NotFoundException.of("InspectionResponse", request.responseId()));
            if (!response.getInspection().getId().equals(inspectionId)) {
                throw new BusinessRuleException("RESPONSE_INSPECTION_MISMATCH", "The response does not belong to this inspection");
            }
        } else if (clientOperationId != null && item != null) {
            response = responseRepository.findByInspectionItemId(item.getId()).orElse(null);
        }
        NonConformity nc = new NonConformity();
        nc.setClientOperationId(clientOperationId);
        nc.setInspection(inspection);
        nc.setInspectionItem(item);
        nc.setResponse(response);
        nc.setTitle(request.title());
        nc.setDescription(request.description());
        nc.setSeverity(request.severity());
        nc.setStatus(NonConformityStatus.OPEN);
        nc.setCreatedBy(actor);
        nc.setCreatedAtDevice(Instant.now());
        nc.setServerReceivedAt(Instant.now());
        nc = nonConformityRepository.save(nc);
        auditService.record(inspectionId, actor.getId(), "NON_CONFORMITY_CREATED", "NonConformity", nc.getId());
        return nc;
    }

    @Transactional(readOnly = true)
    public List<NonConformity> listByInspection(UUID inspectionId) {
        return nonConformityRepository.findByInspectionId(inspectionId);
    }

    @Transactional(readOnly = true)
    public List<NonConformity> listByInspection(UUID inspectionId, User actor) {
        Inspection inspection = inspectionService.getAuthorized(inspectionId, actor);
        return nonConformityRepository.findByInspectionId(inspection.getId());
    }

    @Transactional(readOnly = true)
    public Page<NonConformity> listForActor(User actor, UUID inspectionId, NonConformitySeverity severity,
                                            NonConformityStatus status, Pageable pageable) {
        if (actor.getRole() != Role.ADMIN && actor.getRole() != Role.SUPERVISOR
                && actor.getRole() != Role.TECHNICIAN) {
            throw new ForbiddenOperationException("You do not have access to non-conformities");
        }

        Specification<NonConformity> specification = (root, query, criteriaBuilder) -> {
            var predicates = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
            if (inspectionId != null) {
                predicates.add(criteriaBuilder.equal(root.get("inspection").get("id"), inspectionId));
            }
            if (severity != null) {
                predicates.add(criteriaBuilder.equal(root.get("severity"), severity));
            }
            if (status != null) {
                predicates.add(criteriaBuilder.equal(root.get("status"), status));
            }
            if (actor.getRole() == Role.SUPERVISOR) {
                predicates.add(criteriaBuilder.equal(root.get("inspection").get("supervisor").get("id"), actor.getId()));
            }
            if (actor.getRole() == Role.TECHNICIAN) {
                predicates.add(criteriaBuilder.equal(root.get("inspection").get("technician").get("id"), actor.getId()));
            }
            return criteriaBuilder.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
        return nonConformityRepository.findAll(specification, pageable);
    }

    @Transactional(readOnly = true)
    public NonConformity getById(UUID id) {
        return nonConformityRepository.findById(id).orElseThrow(() -> NotFoundException.of("NonConformity", id));
    }

    public void requireReadAccess(NonConformity nc, User actor) {
        inspectionService.requireReadAccess(nc.getInspection(), actor);
    }

    /**
     * Busca a NC garantindo que ela pertence à inspeção da rota e que o usuário pode lê-la.
     * Roda dentro da transação: a inspeção é carregada sob demanda (open-in-view desligado).
     */
    @Transactional(readOnly = true)
    public NonConformity getInScope(UUID inspectionId, UUID id, User actor) {
        NonConformity nc = getById(id);
        if (!nc.getInspection().getId().equals(inspectionId)) {
            throw NotFoundException.of("NonConformity", id);
        }
        requireReadAccess(nc, actor);
        return nc;
    }

    public NonConformity update(UUID id, UpdateNonConformityRequest request, User actor) {
        NonConformity nc = getById(id);
        requireReadAccess(nc, actor);
        ensureMutable(nc);
        if (request.severity() == com.fieldops.review.domain.NonConformitySeverity.CRITICAL
                && (request.description() == null || request.description().isBlank())) {
            throw new BusinessRuleException("DESCRIPTION_REQUIRED", "Critical non-conformities require a description");
        }
        nc.setTitle(request.title());
        nc.setDescription(request.description());
        nc.setSeverity(request.severity());
        return nonConformityRepository.save(nc);
    }

    public NonConformity updateStatus(UUID id, NonConformityStatus status, User actor) {
        NonConformity nc = getById(id);
        requireReadAccess(nc, actor);
        if (actor.getRole() != Role.SUPERVISOR || !nc.getInspection().getSupervisor().getId().equals(actor.getId())) {
            throw new ForbiddenOperationException("Only the assigned supervisor can change non-conformity status");
        }
        ensureMutable(nc);
        nc.setStatus(status);
        nc = nonConformityRepository.save(nc);
        auditService.record(nc.getInspection().getId(), actor.getId(), "NON_CONFORMITY_STATUS_CHANGED", "NonConformity", nc.getId());
        return nc;
    }

    private void ensureMutable(NonConformity nc) {
        if (nc.getInspection().getStatus() == com.fieldops.inspection.domain.InspectionStatus.APPROVED
                || nc.getInspection().getStatus() == com.fieldops.inspection.domain.InspectionStatus.CANCELED) {
            throw new BusinessRuleException("INSPECTION_LOCKED", "Non-conformities on this inspection are immutable");
        }
    }
}
