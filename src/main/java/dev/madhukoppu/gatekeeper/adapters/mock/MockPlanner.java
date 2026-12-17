package dev.madhukoppu.gatekeeper.adapters.mock;

import dev.madhukoppu.gatekeeper.application.port.PlanVariables;
import dev.madhukoppu.gatekeeper.application.port.PlannerPort;
import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;
import dev.madhukoppu.gatekeeper.domain.plan.ResourceChange;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Produces the same kind of PlanSummary the Terraform adapter would, from the in-memory workload. */
@Component
@ConditionalOnProperty(name = "gatekeeper.mode", havingValue = "mock", matchIfMissing = true)
public class MockPlanner implements PlannerPort {

    private final MockWorkload workload;
    private final JsonMapper json;

    public MockPlanner(MockWorkload workload, JsonMapper json) {
        this.workload = workload;
        this.json = json;
    }

    @Override
    public PlanResult plan(PlanVariables v) {
        List<Instance> current = workload.instances();
        Instance first = current.isEmpty() ? null : current.getFirst();
        int count = v.instanceCount() != null ? v.instanceCount() : current.size();
        double ocpus = v.ocpus() != null ? v.ocpus() : first != null ? first.ocpus() : 1;
        double mem = v.memoryGb() != null ? v.memoryGb() : first != null ? first.memoryGb() : 6;
        String name = v.displayName() != null ? v.displayName()
                : first != null ? first.displayName().replaceAll("-\\d+$", "") : "web";
        String cidr = v.sshSourceCidr() != null ? v.sshSourceCidr() : workload.sshSourceCidr();

        List<ResourceChange> changes = new ArrayList<>();
        for (int i = 0; i < Math.max(count, current.size()); i++) {
            String address = "oci_core_instance.workload[" + i + "]";
            Map<String, String> after = Map.of("shape", MockWorkload.SHAPE, "ocpus", fmt(ocpus), "memory_in_gbs", fmt(mem),
                    "display_name", name + "-" + (i + 1), "preserve_boot_volume", "false");
            if (i >= current.size()) {
                changes.add(new ResourceChange(address, "oci_core_instance", List.of("create"), Map.of(), after));
                continue;
            }
            Instance c = current.get(i);
            Map<String, String> before = Map.of("shape", c.shape(), "ocpus", fmt(c.ocpus()), "memory_in_gbs",
                    fmt(c.memoryGb()), "display_name", c.displayName(), "preserve_boot_volume", "false");
            if (i >= count) {
                changes.add(new ResourceChange(address, "oci_core_instance", List.of("delete"), before, Map.of()));
            } else if (!before.equals(after)) {
                changes.add(new ResourceChange(address, "oci_core_instance", List.of("update"), before, after));
            } else {
                changes.add(new ResourceChange(address, "oci_core_instance", List.of("no-op"), before, after));
            }
        }
        if (!cidr.equals(workload.sshSourceCidr())) {
            changes.add(new ResourceChange("oci_core_security_list.workload", "oci_core_security_list", List.of("update"),
                    Map.of("ingress_tcp_22", workload.sshSourceCidr(), "ingress_tcp_443", "0.0.0.0/0"),
                    Map.of("ingress_tcp_22", cidr, "ingress_tcp_443", "0.0.0.0/0")));
        }

        Map<String, Object> desired = new LinkedHashMap<>();
        desired.put("instance_count", count);
        desired.put("ocpus", ocpus);
        desired.put("memory_in_gbs", mem);
        desired.put("display_name", name);
        desired.put("ssh_source_cidr", cidr);
        // A real plan file differs on every run too (it embeds a timestamp); the nonce mimics that.
        byte[] bytes = json.writeValueAsString(Map.of("format", "gatekeeper-mock-plan/1", "nonce", UUID.randomUUID().toString(),
                "desired", desired)).getBytes(StandardCharsets.UTF_8);
        return new PlanResult(bytes, new PlanSummary(changes));
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
    }
}
