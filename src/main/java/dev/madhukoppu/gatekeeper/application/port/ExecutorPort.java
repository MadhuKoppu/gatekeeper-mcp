package dev.madhukoppu.gatekeeper.application.port;

import dev.madhukoppu.gatekeeper.domain.cloud.PowerAction;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;

/** Performs changes. Only ExecutionService calls this, and only after a successful claim. */
public interface ExecutorPort {

    ExecutionResult applyPlan(StoredPlan plan);

    ExecutionResult powerAction(String instanceId, PowerAction action, String idempotencyKey);

    record ExecutionResult(boolean success, String output) {

        public static ExecutionResult ok(String output) {
            return new ExecutionResult(true, output);
        }

        public static ExecutionResult failed(String output) {
            return new ExecutionResult(false, output);
        }
    }
}
