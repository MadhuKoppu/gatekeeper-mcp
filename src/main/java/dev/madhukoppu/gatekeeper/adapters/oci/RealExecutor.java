package dev.madhukoppu.gatekeeper.adapters.oci;

import dev.madhukoppu.gatekeeper.adapters.terraform.TerraformCli;
import dev.madhukoppu.gatekeeper.application.port.ExecutorPort;
import dev.madhukoppu.gatekeeper.domain.cloud.PowerAction;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Real changes: power actions through the OCI SDK, plans through the Terraform CLI. */
@Component
@ConditionalOnProperty(name = "gatekeeper.mode", havingValue = "real")
public class RealExecutor implements ExecutorPort {

    private final OciCloudAdapter oci;
    private final TerraformCli terraform;

    public RealExecutor(OciCloudAdapter oci, TerraformCli terraform) {
        this.oci = oci;
        this.terraform = terraform;
    }

    @Override
    public ExecutionResult applyPlan(StoredPlan plan) {
        return terraform.apply(plan);
    }

    @Override
    public ExecutionResult powerAction(String instanceId, PowerAction action, String idempotencyKey) {
        return ExecutionResult.ok(oci.powerAction(instanceId, action, idempotencyKey));
    }
}
