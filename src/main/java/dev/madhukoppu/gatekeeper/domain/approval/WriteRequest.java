package dev.madhukoppu.gatekeeper.domain.approval;

import dev.madhukoppu.gatekeeper.domain.Tool;

/** A gated write. Exactly one of {@code planHash} / {@code instanceId} is set. */
public record WriteRequest(Tool tool, String planHash, String instanceId, String actor) {

    public static WriteRequest apply(String planHash, String actor) {
        return new WriteRequest(Tool.APPLY_PLAN, planHash, null, actor);
    }

    public static WriteRequest power(Tool tool, String instanceId, String actor) {
        return new WriteRequest(tool, null, instanceId, actor);
    }

    /** Canonical argument string; its hash goes into the audit log. */
    public String canonicalArgs() {
        return planHash != null ? "planHash=" + planHash : "instanceId=" + instanceId;
    }

    /** Idempotency key: approval id + exactly what was approved. */
    public String idempotencyKey(java.util.UUID approvalId) {
        return approvalId + ":" + tool.mcpName() + ":" + (planHash != null ? planHash : instanceId);
    }
}
