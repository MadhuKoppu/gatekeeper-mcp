package dev.madhukoppu.gatekeeper.adapters.mcp;

import dev.madhukoppu.gatekeeper.adapters.mcp.McpViews.ApprovalView;
import dev.madhukoppu.gatekeeper.adapters.mcp.McpViews.InstanceView;
import dev.madhukoppu.gatekeeper.adapters.mcp.McpViews.PlanView;
import dev.madhukoppu.gatekeeper.adapters.mcp.McpViews.UsageView;
import dev.madhukoppu.gatekeeper.application.GateOutcome;
import dev.madhukoppu.gatekeeper.application.GateService;
import dev.madhukoppu.gatekeeper.application.ReadService;
import dev.madhukoppu.gatekeeper.application.port.PlanVariables;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.approval.WriteRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.ai.mcp.annotation.context.McpModernRequestContext;
import org.springframework.stereotype.Component;

/**
 * The MCP surface. Thin on purpose: it identifies the caller, maps arguments, and hands off to the application
 * layer. No safety logic lives here.
 */
@Component
public class GatekeeperTools {

    private final ReadService reads;
    private final GateService gate;

    public GatekeeperTools(ReadService reads, GateService gate) {
        this.reads = reads;
        this.gate = gate;
    }

    @McpTool(name = "list_instances", description = "List compute instances in the managed OCI compartment.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true))
    public List<InstanceView> listInstances(McpModernRequestContext ctx) {
        return reads.listInstances(ActorContext.actor(ctx)).stream().map(InstanceView::of).toList();
    }

    @McpTool(name = "free_tier_usage", description = "Ampere A1 OCPU and memory in use versus the Always Free limits.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true))
    public UsageView freeTierUsage(McpModernRequestContext ctx) {
        return UsageView.of(reads.freeTierUsage(ActorContext.actor(ctx)));
    }

    @McpTool(name = "terraform_plan", description = """
            Plan a change to the managed workload and store the plan file. Only these variables can change; \
            omitted ones keep their current value. Returns a summary and a planHash. Planning changes nothing.""",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false))
    public PlanView terraformPlan(McpModernRequestContext ctx,
            @McpToolParam(description = "Number of A1 instances, 0-4", required = false) Integer instanceCount,
            @McpToolParam(description = "OCPUs per instance", required = false) Double ocpus,
            @McpToolParam(description = "Memory in GB per instance", required = false) Double memoryGb,
            @McpToolParam(description = "Display name prefix", required = false) String displayName,
            @McpToolParam(description = "CIDR allowed to reach SSH, e.g. 203.0.113.7/32", required = false) String sshSourceCidr) {
        PlanVariables vars = new PlanVariables(instanceCount, ocpus, memoryGb, displayName, sshSourceCidr);
        return PlanView.of(reads.plan(vars, ActorContext.actor(ctx)));
    }

    @McpTool(name = "approval_status", description = "Status of a gated action: PENDING_APPROVAL, APPROVED, EXECUTING, SUCCEEDED, FAILED, REJECTED, EXPIRED or INTERRUPTED.",
            annotations = @McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true))
    public ApprovalView approvalStatus(McpModernRequestContext ctx,
            @McpToolParam(description = "approvalId returned by a write tool") String approvalId) {
        UUID id;
        try {
            id = UUID.fromString(approvalId);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("approvalId must be a UUID");
        }
        return reads.approvalStatus(id, ActorContext.actor(ctx)).map(ApprovalView::of)
                .orElseThrow(() -> new IllegalArgumentException("no approval with id " + approvalId));
    }

    @McpTool(name = "apply_plan", description = """
            Apply exactly the stored plan with this hash. Gated: may run now, need human approval (returns \
            approvalId), or be denied by policy.""",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = false))
    public GateOutcome applyPlan(McpModernRequestContext ctx,
            @McpToolParam(description = "planHash returned by terraform_plan") String planHash) {
        return gate.submit(WriteRequest.apply(planHash, ActorContext.actor(ctx)));
    }

    @McpTool(name = "stop_instance", description = "Stop (soft stop) a compute instance. Gated.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = true, idempotentHint = true))
    public GateOutcome stopInstance(McpModernRequestContext ctx,
            @McpToolParam(description = "Instance OCID") String instanceId) {
        return gate.submit(WriteRequest.power(Tool.STOP_INSTANCE, instanceId, ActorContext.actor(ctx)));
    }

    @McpTool(name = "start_instance", description = "Start a stopped compute instance. Gated.",
            annotations = @McpAnnotations(readOnlyHint = false, destructiveHint = false, idempotentHint = true))
    public GateOutcome startInstance(McpModernRequestContext ctx,
            @McpToolParam(description = "Instance OCID") String instanceId) {
        return gate.submit(WriteRequest.power(Tool.START_INSTANCE, instanceId, ActorContext.actor(ctx)));
    }
}
