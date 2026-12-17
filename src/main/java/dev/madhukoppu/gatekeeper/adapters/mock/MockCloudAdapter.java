package dev.madhukoppu.gatekeeper.adapters.mock;

import dev.madhukoppu.gatekeeper.application.port.CloudReadPort;
import dev.madhukoppu.gatekeeper.application.port.ExecutorPort;
import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import dev.madhukoppu.gatekeeper.domain.cloud.PowerAction;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "gatekeeper.mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudAdapter implements CloudReadPort, ExecutorPort {

    private final MockWorkload workload;
    private final JsonMapper json;

    public MockCloudAdapter(MockWorkload workload, JsonMapper json) {
        this.workload = workload;
        this.json = json;
    }

    @Override
    public List<Instance> listInstances() {
        return workload.instances();
    }

    @Override
    public Optional<Instance> getInstance(String instanceId) {
        return workload.find(instanceId);
    }

    @Override
    public ExecutionResult applyPlan(StoredPlan plan) {
        workload.countExecution();
        JsonNode desired = json.readTree(plan.bytes()).get("desired");
        workload.converge(desired.get("instance_count").asInt(), desired.get("ocpus").asDouble(),
                desired.get("memory_in_gbs").asDouble(), desired.get("display_name").asString(),
                desired.get("ssh_source_cidr").asString());
        return ExecutionResult.ok("mock apply complete: " + plan.summary().headline());
    }

    @Override
    public ExecutionResult powerAction(String instanceId, PowerAction action, String idempotencyKey) {
        workload.countExecution();
        if (workload.find(instanceId).isEmpty()) {
            return ExecutionResult.failed("instance not found");
        }
        workload.setState(instanceId, action.targetState());
        return ExecutionResult.ok("mock " + action.name().toLowerCase() + " complete, instance is " + action.targetState());
    }
}
