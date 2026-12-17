package dev.madhukoppu.gatekeeper.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierLimits;
import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierUsage;
import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;
import dev.madhukoppu.gatekeeper.domain.plan.ResourceChange;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyConfig;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyInput;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyRules;
import dev.madhukoppu.gatekeeper.domain.policy.RuleViolation;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class PolicyRulesTest {

    static final FreeTierLimits LIMITS = new FreeTierLimits(2, 12);
    static final String A1 = "VM.Standard.A1.Flex";

    final PolicyRules rules = new PolicyRules(new PolicyConfig(LIMITS, false, PolicyConfig.DEFAULT_FREE_SHAPES));
    final PolicyRules rulesWithOverride = new PolicyRules(new PolicyConfig(LIMITS, true, PolicyConfig.DEFAULT_FREE_SHAPES));

    /** One running A1 instance with 1 OCPU / 6 GB. */
    final FreeTierUsage usage = FreeTierUsage.of(
            List.of(new Instance("ocid1.instance.oc1.mock.inst0001", "web-1", A1, 1, 6, "RUNNING")), LIMITS);

    Optional<RuleViolation> check(PolicyRules r, ResourceChange... changes) {
        return r.evaluate(new PolicyInput(Tool.APPLY_PLAN, new PlanSummary(List.of(changes)), null, usage));
    }

    static Map<String, String> instance(String shape, double ocpus, double mem, boolean preserve) {
        return Map.of("shape", shape, "ocpus", Double.toString(ocpus), "memory_in_gbs", Double.toString(mem),
                "preserve_boot_volume", Boolean.toString(preserve));
    }

    @Nested
    class HardDenyIrreversible {

        @Test
        void terminatingAnInstanceWithoutPreservingTheBootVolumeIsDenied() {
            var c = new ResourceChange("oci_core_instance.web", "oci_core_instance", List.of("delete"),
                    instance(A1, 1, 6, false), null);
            assertThat(check(rules, c)).get().extracting(RuleViolation::ruleId).isEqualTo(PolicyRules.R1);
            assertThat(check(rules, c).get().overridable()).isFalse();
        }

        @Test
        void replacingAnInstanceCountsAsDeletingItsBootVolume() {
            var c = new ResourceChange("oci_core_instance.web", "oci_core_instance", List.of("delete", "create"),
                    instance(A1, 1, 6, false), instance(A1, 1, 6, false));
            assertThat(check(rules, c)).get().extracting(RuleViolation::ruleId).isEqualTo(PolicyRules.R1);
        }

        @Test
        void terminatingWithPreservedBootVolumeIsNotABootVolumeDeletion() {
            var c = new ResourceChange("oci_core_instance.web", "oci_core_instance", List.of("delete"),
                    instance(A1, 1, 6, true), null);
            assertThat(check(rules, c)).isEmpty();
        }

        @Test
        void deletingABootVolumeResourceIsDenied() {
            var c = new ResourceChange("oci_core_boot_volume.bv", "oci_core_boot_volume", List.of("delete"), Map.of(), null);
            assertThat(check(rules, c)).get().extracting(RuleViolation::ruleId).isEqualTo(PolicyRules.R1);
        }

        @Test
        void deletingABlockVolumeOrBucketIsDenied() {
            var vol = new ResourceChange("oci_core_volume.data", "oci_core_volume", List.of("delete"), Map.of(), null);
            var bucket = new ResourceChange("oci_objectstorage_bucket.b", "oci_objectstorage_bucket", List.of("delete"), Map.of(), null);
            assertThat(check(rules, vol)).get().extracting(RuleViolation::ruleId).isEqualTo(PolicyRules.R2);
            assertThat(check(rules, bucket)).get().extracting(RuleViolation::ruleId).isEqualTo(PolicyRules.R2);
        }

        @Test
        void overrideFlagDoesNotUnlockDataDeletion() {
            var vol = new ResourceChange("oci_core_volume.data", "oci_core_volume", List.of("delete"), Map.of(), null);
            assertThat(check(rulesWithOverride, vol).get().overridable()).isFalse();
        }
    }

    @Nested
    class FreeTier {

        @Test
        void growingWithinTheLimitIsAllowed() {
            var c = new ResourceChange("oci_core_instance.web", "oci_core_instance", List.of("update"),
                    instance(A1, 1, 6, false), instance(A1, 2, 12, false));
            assertThat(check(rules, c)).isEmpty();
        }

        @Test
        void exceedingOcpusIsDenied() {
            var c = new ResourceChange("oci_core_instance.web", "oci_core_instance", List.of("update"),
                    instance(A1, 1, 6, false), instance(A1, 3, 12, false));
            var v = check(rules, c);
            assertThat(v).get().extracting(RuleViolation::ruleId).isEqualTo(PolicyRules.R3);
            assertThat(v.get().overridable()).isFalse();
        }

        @Test
        void addingASecondInstanceThatBreaksMemoryIsDenied() {
            var c = new ResourceChange("oci_core_instance.web2", "oci_core_instance", List.of("create"),
                    null, instance(A1, 1, 8, false));
            assertThat(check(rules, c)).get().extracting(RuleViolation::ruleId).isEqualTo(PolicyRules.R3);
        }

        @Test
        void withTheOverrideOnExceedingBecomesOverridableNotAllowed() {
            var c = new ResourceChange("oci_core_instance.web", "oci_core_instance", List.of("update"),
                    instance(A1, 1, 6, false), instance(A1, 4, 24, false));
            var v = check(rulesWithOverride, c);
            assertThat(v).isPresent();
            assertThat(v.get().overridable()).isTrue();
        }

        @Test
        void paidShapeIsDenied() {
            var c = new ResourceChange("oci_core_instance.big", "oci_core_instance", List.of("create"),
                    null, instance("VM.Standard.E5.Flex", 1, 8, false));
            assertThat(check(rules, c)).get().extracting(RuleViolation::ruleId).isEqualTo(PolicyRules.R4);
        }
    }

    @Test
    void tagOnlyChangeIsLeftToTheModel() {
        var c = new ResourceChange("oci_core_vcn.main", "oci_core_vcn", List.of("update"),
                Map.of("display_name", "a"), Map.of("display_name", "b"));
        assertThat(check(rules, c)).isEmpty();
    }
}
