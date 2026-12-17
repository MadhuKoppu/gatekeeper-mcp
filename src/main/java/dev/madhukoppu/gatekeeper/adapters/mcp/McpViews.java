package dev.madhukoppu.gatekeeper.adapters.mcp;

import dev.madhukoppu.gatekeeper.domain.approval.Approval;
import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierUsage;
import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import dev.madhukoppu.gatekeeper.domain.plan.ResourceChange;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import java.util.List;

/** Response shapes for the agent. Kept flat and explicit so the model reading them cannot misread them. */
final class McpViews {

    private McpViews() {
    }

    record InstanceView(String id, String displayName, String shape, double ocpus, double memoryGb, String lifecycleState) {
        static InstanceView of(Instance i) {
            return new InstanceView(i.id(), i.displayName(), i.shape(), i.ocpus(), i.memoryGb(), i.lifecycleState());
        }
    }

    record UsageView(double usedOcpus, double limitOcpus, double usedMemoryGb, double limitMemoryGb,
                     double headroomOcpus, double headroomMemoryGb) {
        static UsageView of(FreeTierUsage u) {
            return new UsageView(u.usedOcpus(), u.limits().ocpus(), u.usedMemoryGb(), u.limits().memoryGb(),
                    u.limits().ocpus() - u.usedOcpus(), u.limits().memoryGb() - u.usedMemoryGb());
        }
    }

    record PlanView(String planHash, String summary, List<ChangeView> changes, String next) {
        static PlanView of(StoredPlan p) {
            return new PlanView(p.hash(), p.summary().headline(),
                    p.summary().effectiveChanges().stream().map(ChangeView::of).toList(),
                    p.summary().effectiveChanges().isEmpty()
                            ? "No changes. Nothing to apply."
                            : "To apply exactly this plan, call apply_plan with planHash=" + p.hash());
        }
    }

    record ChangeView(String address, List<String> actions, Object before, Object after) {
        static ChangeView of(ResourceChange c) {
            return new ChangeView(c.address(), c.actions(), c.before(), c.after());
        }
    }

    record ApprovalView(String approvalId, String tool, String status, String reason, String outcome, String decidedBy) {
        static ApprovalView of(Approval a) {
            return new ApprovalView(a.id().toString(), a.request().tool().mcpName(), a.status().name(), a.reason(),
                    a.outcome(), a.decidedBy());
        }
    }
}
