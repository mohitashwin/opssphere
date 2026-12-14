package com.opssphere.sla;

import com.opssphere.audit.AuditActions;
import com.opssphere.audit.AuditService;
import com.opssphere.audit.event.AuditEvent;
import com.opssphere.common.exception.ApiException;
import com.opssphere.incident.IncidentPriority;
import com.opssphere.incident.SlaPolicy;
import com.opssphere.incident.SlaPolicyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * SLA policy configuration (FR-S1). Policies are per-priority singletons;
 * edits only affect incidents created afterwards (FR-S6 — deadlines are
 * snapshotted at creation and never rewritten).
 */
@Service
public class SlaPolicyService {

    private final SlaPolicyRepository slaPolicyRepository;
    private final AuditService auditService;

    public SlaPolicyService(SlaPolicyRepository slaPolicyRepository, AuditService auditService) {
        this.slaPolicyRepository = slaPolicyRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<SlaPolicyResponse> list() {
        return slaPolicyRepository.findAll().stream()
                .map(p -> new SlaPolicyResponse(
                        p.getId(), p.getPriority().name(), p.getResolutionMinutes(),
                        p.isActive(), p.getUpdatedAt()))
                .toList();
    }

    @Transactional
    public SlaPolicyResponse update(long id, UpdateSlaPolicyRequest request, long actorId) {
        SlaPolicy policy = slaPolicyRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("SLA policy not found: " + id));
        int before = policy.getResolutionMinutes();
        int after = request.resolutionMinutes();
        if (after == before) {
            return new SlaPolicyResponse(
                    policy.getId(), policy.getPriority().name(), before,
                    policy.isActive(), policy.getUpdatedAt());
        }
        policy.setResolutionMinutes(after);
        SlaPolicy saved = slaPolicyRepository.save(policy);
        auditService.record(new AuditEvent(
                actorId, AuditActions.SLA_POLICY_UPDATED, "SLA_POLICY", saved.getId(),
                saved.getPriority() + " resolution target: " + before + " -> " + after + " minutes", null));
        return new SlaPolicyResponse(
                saved.getId(), saved.getPriority().name(), saved.getResolutionMinutes(),
                saved.isActive(), saved.getUpdatedAt());
    }

    public record SlaPolicyResponse(
            long id, String priority, int resolutionMinutes, boolean active,
            java.time.Instant updatedAt) {
    }

    public record UpdateSlaPolicyRequest(int resolutionMinutes) {
    }
}
