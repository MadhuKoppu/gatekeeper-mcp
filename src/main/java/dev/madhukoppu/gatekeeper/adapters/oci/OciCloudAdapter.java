package dev.madhukoppu.gatekeeper.adapters.oci;

import com.oracle.bmc.core.ComputeClient;
import com.oracle.bmc.core.model.InstanceShapeConfig;
import com.oracle.bmc.core.requests.GetInstanceRequest;
import com.oracle.bmc.core.requests.InstanceActionRequest;
import com.oracle.bmc.core.requests.ListInstancesRequest;
import com.oracle.bmc.model.BmcException;
import dev.madhukoppu.gatekeeper.application.port.CloudReadPort;
import dev.madhukoppu.gatekeeper.domain.Hashing;
import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import dev.madhukoppu.gatekeeper.domain.cloud.PowerAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "gatekeeper.mode", havingValue = "real")
public class OciCloudAdapter implements CloudReadPort {

    private final ComputeClient compute;
    private final String compartmentId;

    public OciCloudAdapter(ComputeClient compute, @Value("${gatekeeper.oci.compartment-id}") String compartmentId) {
        if (compartmentId == null || compartmentId.isBlank()) {
            throw new IllegalStateException("gatekeeper.oci.compartment-id (OCI_COMPARTMENT_ID) must be set in real mode");
        }
        this.compute = compute;
        this.compartmentId = compartmentId;
    }

    @Override
    public List<Instance> listInstances() {
        List<Instance> out = new ArrayList<>();
        ListInstancesRequest req = ListInstancesRequest.builder().compartmentId(compartmentId).build();
        compute.getPaginators().listInstancesRecordIterator(req).forEach(i -> out.add(map(i)));
        return out;
    }

    @Override
    public Optional<Instance> getInstance(String instanceId) {
        try {
            var i = compute.getInstance(GetInstanceRequest.builder().instanceId(instanceId).build()).getInstance();
            // Never act outside the managed compartment, whatever id the agent passes.
            return compartmentId.equals(i.getCompartmentId()) ? Optional.of(map(i)) : Optional.empty();
        } catch (BmcException e) {
            if (e.getStatusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /** opc-retry-token makes the OCI call itself idempotent too: a retried request will not act twice. */
    String powerAction(String instanceId, PowerAction action, String idempotencyKey) {
        var res = compute.instanceAction(InstanceActionRequest.builder()
                .instanceId(instanceId)
                .action(action.ociAction())
                .opcRetryToken(Hashing.sha256Hex(idempotencyKey).substring(0, 64))
                .build());
        return "OCI accepted " + action.ociAction() + ", state " + res.getInstance().getLifecycleState().getValue()
                + ", opc-request-id " + res.getOpcRequestId();
    }

    private static Instance map(com.oracle.bmc.core.model.Instance i) {
        InstanceShapeConfig sc = i.getShapeConfig();
        double ocpus = sc == null || sc.getOcpus() == null ? 0 : sc.getOcpus();
        double mem = sc == null || sc.getMemoryInGBs() == null ? 0 : sc.getMemoryInGBs();
        return new Instance(i.getId(), i.getDisplayName(), i.getShape(), ocpus, mem, i.getLifecycleState().getValue());
    }
}
