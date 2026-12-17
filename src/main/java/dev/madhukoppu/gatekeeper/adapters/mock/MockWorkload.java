package dev.madhukoppu.gatekeeper.adapters.mock;

import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * In-memory stand-in for one OCI compartment running the managed workload (infra/workload). Shared by the mock
 * cloud, planner and executor so a mock apply really changes what list_instances returns.
 */
@Component
@ConditionalOnProperty(name = "gatekeeper.mode", havingValue = "mock", matchIfMissing = true)
public class MockWorkload {

    public static final String SHAPE = "VM.Standard.A1.Flex";

    private final List<Instance> instances = new ArrayList<>();
    private final AtomicInteger seq = new AtomicInteger(1);
    private final AtomicInteger executions = new AtomicInteger();
    private String sshSourceCidr = "203.0.113.7/32";

    public MockWorkload() {
        reset();
    }

    public final synchronized void reset() {
        instances.clear();
        seq.set(1);
        executions.set(0);
        sshSourceCidr = "203.0.113.7/32";
        instances.add(newInstance("web-1", 1, 6, "RUNNING"));
    }

    public synchronized List<Instance> instances() {
        return List.copyOf(instances);
    }

    public synchronized Optional<Instance> find(String id) {
        return instances.stream().filter(i -> i.id().equals(id)).findFirst();
    }

    public synchronized String sshSourceCidr() {
        return sshSourceCidr;
    }

    public synchronized void setState(String id, String state) {
        instances.replaceAll(i -> i.id().equals(id)
                ? new Instance(i.id(), i.displayName(), i.shape(), i.ocpus(), i.memoryGb(), state) : i);
    }

    /** Converge to the desired workload, the way terraform apply would. */
    public synchronized void converge(int count, double ocpus, double memoryGb, String name, String cidr) {
        while (instances.size() > count) {
            instances.removeLast();
        }
        for (int i = 0; i < instances.size(); i++) {
            Instance c = instances.get(i);
            instances.set(i, new Instance(c.id(), name + "-" + (i + 1), SHAPE, ocpus, memoryGb, c.lifecycleState()));
        }
        while (instances.size() < count) {
            instances.add(newInstance(name + "-" + (instances.size() + 1), ocpus, memoryGb, "RUNNING"));
        }
        this.sshSourceCidr = cidr;
    }

    /** How many changes the mock executor actually performed. Tests use this to prove exactly-once. */
    public int executionCount() {
        return executions.get();
    }

    void countExecution() {
        executions.incrementAndGet();
    }

    private Instance newInstance(String name, double ocpus, double mem, String state) {
        return new Instance("ocid1.instance.oc1.mock.inst%04d".formatted(seq.getAndIncrement()), name, SHAPE, ocpus, mem, state);
    }
}
