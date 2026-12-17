package dev.madhukoppu.gatekeeper.application;

import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import java.util.UUID;

/** What a write tool returns to the agent. */
public record GateOutcome(Status status, UUID approvalId, String reason, String message, Double risk,
                          Double pCostsMoney, Double pDestroysData, Double confidence) {

    public enum Status { SUCCEEDED, FAILED, PENDING_APPROVAL, DENIED, IN_PROGRESS }

    static GateOutcome denied(String reason, String message) {
        return new GateOutcome(Status.DENIED, null, reason, message, null, null, null, null);
    }

    static GateOutcome of(Status status, UUID id, String reason, String message, RiskAssessment r) {
        if (r == null || r.isFailure()) {
            return new GateOutcome(status, id, reason, message, null, null, null, null);
        }
        return new GateOutcome(status, id, reason, message, r.risk(), r.pCostsMoney(), r.pDestroysData(), r.confidence());
    }
}
