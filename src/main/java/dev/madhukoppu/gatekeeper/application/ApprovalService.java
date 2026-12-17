package dev.madhukoppu.gatekeeper.application;

import dev.madhukoppu.gatekeeper.application.port.ApprovalRepository;
import dev.madhukoppu.gatekeeper.application.port.PlanStore;
import dev.madhukoppu.gatekeeper.application.port.ToolSwitches;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import java.util.Map;
import dev.madhukoppu.gatekeeper.domain.approval.Approval;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.ActorType;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.Decision;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Human decisions. Approving does not execute: the worker picks up APPROVED rows, so a restart in between is safe. */
@Service
public class ApprovalService {

    private final ApprovalRepository approvals;
    private final PlanStore plans;
    private final ToolSwitches switches;
    private final AuditRecorder audit;
    private final Clock clock;

    public ApprovalService(ApprovalRepository approvals, PlanStore plans, ToolSwitches switches, AuditRecorder audit,
                           Clock clock) {
        this.approvals = approvals;
        this.plans = plans;
        this.switches = switches;
        this.audit = audit;
        this.clock = clock;
    }

    /** The structured diff of the exact plan being approved, so the human reviews what will run. */
    public Optional<PlanSummary> planFor(Approval a) {
        return a.request().planHash() == null ? Optional.empty() : plans.find(a.request().planHash()).map(StoredPlan::summary);
    }

    public Map<Tool, Boolean> switches() {
        return switches.all();
    }

    public void setSwitch(Tool tool, boolean enabled, String approver) {
        switches.set(tool, enabled, approver);
        audit.record(approver, ActorType.HUMAN, tool.mcpName(), "enabled=" + enabled, Decision.ALLOWED, "KILL_SWITCH",
                null, enabled ? "tool enabled" : "tool disabled", null);
    }

    public boolean approve(UUID id, String approver) {
        return decide(id, approver, ApprovalStatus.APPROVED, Decision.APPROVED);
    }

    public boolean reject(UUID id, String approver) {
        return decide(id, approver, ApprovalStatus.REJECTED, Decision.REJECTED);
    }

    private boolean decide(UUID id, String approver, ApprovalStatus to, Decision decision) {
        Optional<Approval> a = approvals.find(id);
        if (a.isEmpty()) {
            return false;
        }
        boolean won = approvals.decide(id, to, approver, clock.instant());
        if (won) {
            audit.record(approver, ActorType.HUMAN, a.get().request().tool().mcpName(),
                    a.get().request().canonicalArgs(), decision, null, a.get().risk(), to.name(), id);
        }
        return won;
    }

    public Optional<Approval> find(UUID id) {
        return approvals.find(id);
    }

    public List<Approval> pending() {
        return approvals.findByStatus(ApprovalStatus.PENDING_APPROVAL, 100);
    }

    public List<Approval> recent() {
        return approvals.findRecent(50);
    }
}
