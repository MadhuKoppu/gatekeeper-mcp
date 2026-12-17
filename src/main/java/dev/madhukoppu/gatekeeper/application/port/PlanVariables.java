package dev.madhukoppu.gatekeeper.application.port;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The only knobs the agent can turn. A fixed, validated variable set keeps the blast radius small and keeps
 * agent text out of the Terraform command line.
 */
public record PlanVariables(Integer instanceCount, Double ocpus, Double memoryGb, String displayName, String sshSourceCidr) {

    private static final Pattern NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 ._-]{0,62}$");
    private static final Pattern CIDR = Pattern.compile("^(\\d{1,3}\\.){3}\\d{1,3}/\\d{1,2}$");

    public PlanVariables {
        if (instanceCount != null && (instanceCount < 0 || instanceCount > 4)) {
            throw new IllegalArgumentException("instanceCount must be 0..4");
        }
        if (ocpus != null && (ocpus < 1 || ocpus > 16)) {
            throw new IllegalArgumentException("ocpus must be 1..16");
        }
        if (memoryGb != null && (memoryGb < 1 || memoryGb > 128)) {
            throw new IllegalArgumentException("memoryGb must be 1..128");
        }
        if (displayName != null && !NAME.matcher(displayName).matches()) {
            throw new IllegalArgumentException("displayName may only contain letters, digits, space, . _ - (max 63)");
        }
        if (sshSourceCidr != null && !CIDR.matcher(sshSourceCidr).matches()) {
            throw new IllegalArgumentException("sshSourceCidr must look like 203.0.113.7/32");
        }
    }

    /** Terraform variable names to values, only for variables that were set. */
    public Map<String, String> asTfVars() {
        Map<String, String> m = new LinkedHashMap<>();
        if (instanceCount != null) m.put("instance_count", instanceCount.toString());
        if (ocpus != null) m.put("ocpus", strip(ocpus));
        if (memoryGb != null) m.put("memory_in_gbs", strip(memoryGb));
        if (displayName != null) m.put("display_name", displayName);
        if (sshSourceCidr != null) m.put("ssh_source_cidr", sshSourceCidr);
        return m;
    }

    private static String strip(double d) {
        return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
    }
}
