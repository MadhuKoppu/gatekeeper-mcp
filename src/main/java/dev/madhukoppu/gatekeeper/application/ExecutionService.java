package dev.madhukoppu.gatekeeper.application;

import dev.madhukoppu.gatekeeper.application.GateOutcome.Status;
import dev.madhukoppu.gatekeeper.application.port.ApprovalRepository;
import dev.madhukoppu.gatekeeper.application.port.CloudReadPort;
import dev.madhukoppu.gatekeeper.application.port.ExecutorPort;
import dev.madhukoppu.gatekeeper.application.port.ExecutorPort.ExecutionResult;
import dev.madhukoppu.gatekeeper.application.port.PlanStore;
import dev.madhukoppu.gatekeeper.application.port.ToolSwitches;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.approval.Approval;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.approval.WriteRequest;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.ActorType;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.Decision;
import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierUsage;
import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import dev.madhukoppu.gatekeeper.domain.cloud.PowerAction;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyInput;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyRules;
import dev.madhukoppu.gatekeeper.domain.policy.RuleViolation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Exactly-once execution. Nothing runs without first winning an atomic claim (APPROVED -> EXECUTING plus a
 * UNIQUE idempotency key). Before running, the kill switch, the plan hash and the hard rules are checked again,
 * because time has passed since the approval.
 */
@Service
public class ExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ExecutionService.class);

    private final ApprovalRepository approvals;
    private final PlanStore plans;
    private final ExecutorPort executor;
    private final CloudReadPort cloud;
    private final ToolSwitches switches;
    private final PolicyRules rules;
    private final AuditRecorder audit;
    private final GateMetrics metrics;
    private final GatekeeperProperties props;
    private final Clock clock;

    public ExecutionService(ApprovalRepository approvals, PlanStore plans, ExecutorPort executor, CloudReadPort cloud,
                            ToolSwitches switches, PolicyRules rules, AuditRecorder audit, GateMetrics metrics,
                            GatekeeperProperties props, Clock clock) {
        this.approvals = approvals;
        this.plans = plans;
        this.executor = executor;
        this.cloud = cloud;
        this.switches = switches;
        this.rules = rules;
        this.audit = audit;
        this.metrics = metrics;
        this.props = props;
        this.clock = clock;
    }

    /** Synchronous path for auto-approved actions. If someone else already claimed it, report that. */
    public GateOutcome executeNow(UUID id) {
        Approval a = approvals.find(id).orElseThrow();
        Instant now = clock.instant();
        if (!approvals.claim(a, now, now.plus(lease(a.request().tool())))) {
            Approval current = approvals.find(id).orElseThrow();
            return GateOutcome.of(Status.IN_PROGRESS, id, current.status().name(), "already claimed", a.risk());
        }
        return runClaimed(a);
    }

    /** Worker path: claim and run every APPROVED row, one at a time. Returns how many ran. */
    public int drainApproved() {
        int n = 0;
        while (true) {
            Instant now = clock.instant();
            Optional<Approval> next = approvals.claimNext(now, now.minus(props.execution().autoGrace()), this::lease);
            if (next.isEmpty()) {
                return n;
            }
            runClaimed(next.get());
            n++;
        }
    }

    Duration lease(Tool tool) {
        return tool == Tool.APPLY_PLAN ? props.execution().applyLease() : props.execution().powerLease();
    }

    private GateOutcome runClaimed(Approval a) {
        WriteRequest req = a.request();
        String failure = preflight(req);
        ExecutionResult result;
        if (failure != null) {
            result = ExecutionResult.failed(failure);
        } else {
            try {
                result = req.tool() == Tool.APPLY_PLAN
                        ? executor.applyPlan(plans.find(req.planHash()).orElseThrow())
                        : executor.powerAction(req.instanceId(),
                                req.tool() == Tool.STOP_INSTANCE ? PowerAction.STOP : PowerAction.START,
                                req.idempotencyKey(a.id()));
            } catch (RuntimeException e) {
                log.warn("execution failed approvalId={}", a.id(), e);
                result = ExecutionResult.failed(e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }

        ApprovalStatus to = result.success() ? ApprovalStatus.SUCCEEDED : ApprovalStatus.FAILED;
        approvals.finish(a.id(), ApprovalStatus.EXECUTING, to, result.output(), clock.instant());
        audit.record("system:executor", ActorType.SYSTEM, req.tool().mcpName(), req.canonicalArgs(),
                result.success() ? Decision.EXECUTED : Decision.FAILED, null, a.risk(), result.output(), a.id());
        metrics.execution(to.name().toLowerCase());
        log.info("execution finished approvalId={} tool={} status={}", a.id(), req.tool().mcpName(), to);
        return GateOutcome.of(result.success() ? Status.SUCCEEDED : Status.FAILED, a.id(), to.name(), result.output(), a.risk());
    }

    /** Re-checks that must hold at execution time, not just at approval time. Returns a failure reason or null. */
    private String preflight(WriteRequest req) {
        if (!switches.isEnabled(req.tool())) {
            return "kill_switch: " + req.tool().mcpName() + " was disabled after approval";
        }
        StoredPlan plan = null;
        Instance target = null;
        if (req.tool() == Tool.APPLY_PLAN) {
            plan = plans.find(req.planHash()).orElse(null);
            if (plan == null) {
                return "plan_missing: " + req.planHash();
            }
            if (!plan.integrityOk()) {
                return "hash_mismatch: stored plan bytes no longer match the approved hash";
            }
        } else {
            target = cloud.getInstance(req.instanceId()).orElse(null);
            if (target == null) {
                return "instance_missing";
            }
        }
        FreeTierUsage usage = FreeTierUsage.of(cloud.listInstances(), rules.limits());
        Optional<RuleViolation> v = rules.evaluate(new PolicyInput(req.tool(), plan == null ? null : plan.summary(), target, usage));
        if (v.isPresent() && !v.get().overridable()) {
            return "rule_at_execution: " + v.get().ruleId() + ": " + v.get().message();
        }
        return null;
    }

    /**
     * Rows stuck in EXECUTING belong to a process that died. Never blindly re-run: check the real world for power
     * actions; for plans, require a fresh plan and approval.
     */
    public int reconcile(boolean all) {
        Instant now = clock.instant();
        List<Approval> stale = approvals.findStaleExecuting(all ? now.plus(Duration.ofDays(36500)) : now);
        for (Approval a : stale) {
            WriteRequest req = a.request();
            ApprovalStatus to = ApprovalStatus.INTERRUPTED;
            String outcome = "interrupted: process stopped mid-execution; re-plan and re-approve";
            if (req.tool() != Tool.APPLY_PLAN) {
                PowerAction action = req.tool() == Tool.STOP_INSTANCE ? PowerAction.STOP : PowerAction.START;
                Optional<Instance> i = cloud.getInstance(req.instanceId());
                if (i.isPresent() && action.targetState().equals(i.get().lifecycleState())) {
                    to = ApprovalStatus.SUCCEEDED;
                    outcome = "reconciled: instance is " + action.targetState();
                }
            }
            if (approvals.finish(a.id(), ApprovalStatus.EXECUTING, to, outcome, now)) {
                audit.record("system:reconciler", ActorType.SYSTEM, req.tool().mcpName(), req.canonicalArgs(),
                        to == ApprovalStatus.SUCCEEDED ? Decision.EXECUTED : Decision.FAILED, null, a.risk(), outcome, a.id());
                metrics.execution(to.name().toLowerCase());
                log.warn("reconciled approvalId={} -> {}", a.id(), to);
            }
        }
        return stale.size();
    }
}
