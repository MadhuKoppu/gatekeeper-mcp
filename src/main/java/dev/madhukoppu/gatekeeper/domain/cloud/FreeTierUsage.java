package dev.madhukoppu.gatekeeper.domain.cloud;

import java.util.List;

public record FreeTierUsage(double usedOcpus, double usedMemoryGb, FreeTierLimits limits) {

    public static FreeTierUsage of(List<Instance> instances, FreeTierLimits limits) {
        double ocpus = 0;
        double mem = 0;
        for (Instance i : instances) {
            if (i.isA1() && i.countsTowardsUsage()) {
                ocpus += i.ocpus();
                mem += i.memoryGb();
            }
        }
        return new FreeTierUsage(ocpus, mem, limits);
    }

    public boolean wouldExceed(double extraOcpus, double extraMemoryGb) {
        return usedOcpus + extraOcpus > limits.ocpus() + 1e-9 || usedMemoryGb + extraMemoryGb > limits.memoryGb() + 1e-9;
    }
}
