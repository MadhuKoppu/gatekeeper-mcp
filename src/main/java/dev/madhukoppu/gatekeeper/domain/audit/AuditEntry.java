package dev.madhukoppu.gatekeeper.domain.audit;

import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import java.util.UUID;

/** One append-only audit row: who called what, what the gate decided, and what happened. */
public record AuditEntry(String actor, ActorType actorType, String tool, String argsHash, Decision decision,
                         String ruleId, RiskAssessment risk, String outcome, UUID approvalId) {

    public enum ActorType { AGENT, HUMAN, SYSTEM }

    public enum Decision { ALLOWED, AUTO_APPROVED, PENDING, DENIED, APPROVED, REJECTED, EXECUTED, FAILED, ERROR }
}
