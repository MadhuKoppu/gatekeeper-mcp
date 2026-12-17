package dev.madhukoppu.gatekeeper.application;

import dev.madhukoppu.gatekeeper.application.port.CloudReadPort;
import dev.madhukoppu.gatekeeper.application.port.PlanStore;
import dev.madhukoppu.gatekeeper.application.port.PlanVariables;
import dev.madhukoppu.gatekeeper.application.port.PlannerPort;
import dev.madhukoppu.gatekeeper.application.port.ToolSwitches;
import dev.madhukoppu.gatekeeper.domain.Hashing;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.approval.Approval;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.ActorType;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.Decision;
import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierUsage;
import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyRules;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Read tools: no gate, but still kill-switchable and still audited. */
@Service
public class ReadService {

    private final CloudReadPort cloud;
    private final PlannerPort planner;
    private final PlanStore plans;
    private final ApprovalService approvals;
    private final ToolSwitches switches;
    private final PolicyRules rules;
    private final AuditRecorder audit;
    private final Clock clock;

    public ReadService(CloudReadPort cloud, PlannerPort planner, PlanStore plans, ApprovalService approvals,
                       ToolSwitches switches, PolicyRules rules, AuditRecorder audit, Clock clock) {
        this.cloud = cloud;
        this.planner = planner;
        this.plans = plans;
        this.approvals = approvals;
        this.switches = switches;
        this.rules = rules;
        this.audit = audit;
        this.clock = clock;
    }

    public List<Instance> listInstances(String actor) {
        guard(Tool.LIST_INSTANCES, actor, "");
        List<Instance> list = cloud.listInstances();
        ok(Tool.LIST_INSTANCES, actor, "", list.size() + " instances");
        return list;
    }

    public FreeTierUsage freeTierUsage(String actor) {
        guard(Tool.FREE_TIER_USAGE, actor, "");
        FreeTierUsage u = FreeTierUsage.of(cloud.listInstances(), rules.limits());
        ok(Tool.FREE_TIER_USAGE, actor, "", "%.1f/%.1f OCPU".formatted(u.usedOcpus(), u.limits().ocpus()));
        return u;
    }

    public StoredPlan plan(PlanVariables vars, String actor) {
        String args = vars.asTfVars().toString();
        guard(Tool.TERRAFORM_PLAN, actor, args);
        PlannerPort.PlanResult r = planner.plan(vars);
        StoredPlan stored = new StoredPlan(Hashing.sha256Hex(r.planBytes()), r.planBytes(), r.summary(), actor, clock.instant());
        plans.save(stored);
        ok(Tool.TERRAFORM_PLAN, actor, args, stored.hash() + " " + r.summary().headline());
        return stored;
    }

    public Optional<Approval> approvalStatus(UUID id, String actor) {
        guard(Tool.APPROVAL_STATUS, actor, "approvalId=" + id);
        Optional<Approval> a = approvals.find(id);
        ok(Tool.APPROVAL_STATUS, actor, "approvalId=" + id, a.map(x -> x.status().name()).orElse("NOT_FOUND"));
        return a;
    }

    private void guard(Tool tool, String actor, String args) {
        if (!switches.isEnabled(tool)) {
            audit.record(actor, ActorType.AGENT, tool.mcpName(), args, Decision.DENIED, "KILL_SWITCH", null,
                    "disabled", null);
            throw new ToolDisabledException(tool);
        }
    }

    private void ok(Tool tool, String actor, String args, String outcome) {
        audit.record(actor, ActorType.AGENT, tool.mcpName(), args, Decision.ALLOWED, null, null, outcome, null);
    }

    public static class ToolDisabledException extends RuntimeException {
        public ToolDisabledException(Tool tool) {
            super(tool.mcpName() + " is disabled by the operator (kill switch)");
        }
    }
}
