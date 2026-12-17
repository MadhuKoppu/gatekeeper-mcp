package dev.madhukoppu.gatekeeper.domain.cloud;

import java.util.regex.Pattern;

/** A compute instance as the gate sees it. */
public record Instance(String id, String displayName, String shape, double ocpus, double memoryGb, String lifecycleState) {

    /** OCIDs look like ocid1.instance.oc1.eu-frankfurt-1.abc... ; mock ids use the same shape. */
    private static final Pattern INSTANCE_OCID = Pattern.compile("^ocid1\\.instance\\.[a-z0-9-]+\\.[a-z0-9-]*\\.[a-z0-9]{1,100}$");

    public static boolean isValidId(String id) {
        return id != null && INSTANCE_OCID.matcher(id).matches();
    }

    public boolean isA1() {
        return "VM.Standard.A1.Flex".equals(shape);
    }

    /** Stopped instances still hold their free-tier allocation, so only terminated ones are excluded. */
    public boolean countsTowardsUsage() {
        return !"TERMINATED".equals(lifecycleState) && !"TERMINATING".equals(lifecycleState);
    }
}
