package dev.madhukoppu.gatekeeper.domain.approval;

import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import java.time.Instant;
import java.util.UUID;

public record Approval(UUID id, WriteRequest request, ApprovalStatus status, RiskAssessment risk, String reason,
                       String decidedBy, Instant createdAt, Instant decidedAt, Instant expiresAt,
                       String outcome) {
}
