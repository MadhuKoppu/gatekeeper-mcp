package dev.madhukoppu.gatekeeper.domain.policy;

import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierLimits;
import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;
import dev.madhukoppu.gatekeeper.domain.plan.ResourceChange;
import java.util.Optional;
import java.util.Set;

/**
 * Deterministic hard rules (ADR 0001). They read structured fields only: resource type, change actions,
 * shape and numbers. No free text, so nothing in a plan can talk them out of a decision.
 */
public final class PolicyRules {

    public static final String R1 = "R1_NO_BOOT_VOLUME_DELETE";
    public static final String R2 = "R2_NO_DATA_DELETE";
    public static final String R3 = "R3_FREE_TIER_LIMIT";
    public static final String R4 = "R4_KNOWN_PAID_SHAPE";

    static final Set<String> DATA_TYPES = Set.of(
            "oci_core_volume",
            "oci_objectstorage_bucket",
            "oci_objectstorage_object",
            "oci_database_autonomous_database",
            "oci_database_db_system",
            "oci_mysql_mysql_db_system",
            "oci_nosql_table",
            "oci_file_storage_file_system");

    private final PolicyConfig config;

    public PolicyRules(PolicyConfig config) {
        this.config = config;
    }

    public FreeTierLimits limits() {
        return config.limits();
    }

    public Optional<RuleViolation> evaluate(PolicyInput in) {
        if (in.tool() == Tool.APPLY_PLAN && in.plan() != null) {
            return evaluatePlan(in);
        }
        if (in.tool() == Tool.START_INSTANCE && in.target() != null && in.target().isA1()
                && !in.target().countsTowardsUsage()) {
            // A terminated instance cannot be started; defensive only.
            return Optional.of(new RuleViolation(R3, "instance is terminated", false));
        }
        return Optional.empty();
    }

    private Optional<RuleViolation> evaluatePlan(PolicyInput in) {
        PlanSummary plan = in.plan();
        double deltaOcpus = 0;
        double deltaMem = 0;

        for (ResourceChange c : plan.effectiveChanges()) {
            // R1: boot volumes, directly or via an instance destroyed without preserving its boot volume.
            if (c.deletes() && "oci_core_boot_volume".equals(c.type())) {
                return deny(R1, c.address() + " would delete a boot volume");
            }
            if (c.deletes() && "oci_core_instance".equals(c.type())
                    && !"true".equalsIgnoreCase(c.before().get("preserve_boot_volume"))) {
                return deny(R1, c.address() + " would terminate an instance and delete its boot volume");
            }
            // R2: anything that stores data.
            if (c.deletes() && DATA_TYPES.contains(c.type())) {
                return deny(R2, c.address() + " would delete stored data (" + c.type() + ")");
            }
            if ("oci_core_instance".equals(c.type())) {
                // R4: only known Always Free shapes.
                String shapeAfter = c.after().get("shape");
                if (!c.deletes() && shapeAfter != null && !config.freeShapes().contains(shapeAfter)) {
                    return deny(R4, c.address() + " uses shape " + shapeAfter + ", which is not on the free-shape list");
                }
                // R3 bookkeeping: A1 OCPU / memory delta.
                if (isA1(c.before().get("shape"))) {
                    deltaOcpus -= c.number(c.before(), "ocpus");
                    deltaMem -= c.number(c.before(), "memory_in_gbs");
                }
                if (!c.deletes() || c.creates()) {
                    if (isA1(shapeAfter)) {
                        deltaOcpus += c.number(c.after(), "ocpus");
                        deltaMem += c.number(c.after(), "memory_in_gbs");
                    }
                }
            }
        }

        if (in.usage() != null && in.usage().wouldExceed(deltaOcpus, deltaMem)) {
            String msg = "plan would use %.1f OCPU / %.1f GB of A1, limit is %.1f OCPU / %.1f GB".formatted(
                    in.usage().usedOcpus() + deltaOcpus, in.usage().usedMemoryGb() + deltaMem,
                    config.limits().ocpus(), config.limits().memoryGb());
            return Optional.of(new RuleViolation(R3, msg, config.allowExceedFreeTier()));
        }
        return Optional.empty();
    }

    private static boolean isA1(String shape) {
        return "VM.Standard.A1.Flex".equals(shape);
    }

    private static Optional<RuleViolation> deny(String id, String msg) {
        return Optional.of(new RuleViolation(id, msg, false));
    }
}
