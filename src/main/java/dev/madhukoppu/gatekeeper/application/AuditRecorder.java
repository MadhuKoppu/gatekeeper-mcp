package dev.madhukoppu.gatekeeper.application;

import dev.madhukoppu.gatekeeper.application.port.AuditLog;
import dev.madhukoppu.gatekeeper.domain.Hashing;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.ActorType;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.Decision;
import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Thin helper so every call site writes the same shape of audit row. */
@Component
public class AuditRecorder {

    private final AuditLog log;

    public AuditRecorder(AuditLog log) {
        this.log = log;
    }

    public void record(String actor, ActorType type, String tool, String canonicalArgs, Decision decision,
                       String ruleId, RiskAssessment risk, String outcome, UUID approvalId) {
        log.append(new AuditEntry(actor, type, tool, Hashing.sha256Hex(canonicalArgs == null ? "" : canonicalArgs),
                decision, ruleId, risk, truncate(outcome), approvalId));
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 1000 ? s : s.substring(0, 1000) + "...";
    }
}
