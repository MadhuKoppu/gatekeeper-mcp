package dev.madhukoppu.gatekeeper.adapters.terraform;

import static org.assertj.core.api.Assertions.assertThat;

import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;
import dev.madhukoppu.gatekeeper.domain.plan.ResourceChange;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TerraformPlanParserTest {

    /** Trimmed output of `terraform show -json` for a resize plus a security-list change. */
    static final String SHOW_JSON = """
            {"format_version":"1.2","resource_changes":[
              {"address":"oci_core_instance.workload[0]","mode":"managed","type":"oci_core_instance",
               "change":{"actions":["update"],
                 "before":{"shape":"VM.Standard.A1.Flex","display_name":"web-1","preserve_boot_volume":false,
                           "shape_config":[{"ocpus":1,"memory_in_gbs":6}],"metadata":{"user_data":"c2VjcmV0"}},
                 "after":{"shape":"VM.Standard.A1.Flex","display_name":"web-1","preserve_boot_volume":false,
                          "shape_config":[{"ocpus":2,"memory_in_gbs":12}],"metadata":{"user_data":"c2VjcmV0"}}}},
              {"address":"oci_core_security_list.workload","mode":"managed","type":"oci_core_security_list",
               "change":{"actions":["update"],
                 "before":{"ingress_security_rules":[{"protocol":"6","source":"203.0.113.7/32","tcp_options":[{"min":22,"max":22}]}]},
                 "after":{"ingress_security_rules":[{"protocol":"6","source":"0.0.0.0/0","tcp_options":[{"min":22,"max":22}]}]}}},
              {"address":"data.oci_identity_availability_domains.ads","mode":"data","type":"oci_identity_availability_domains",
               "change":{"actions":["read"],"before":null,"after":{}}},
              {"address":"oci_core_vcn.main","mode":"managed","type":"oci_core_vcn",
               "change":{"actions":["create"],"before":null,"after":{"display_name":"main","cidr_blocks":["10.0.0.0/16"]}}}
            ]}""";

    final TerraformPlanParser parser = new TerraformPlanParser(JsonMapper.builder().build());

    @Test
    void keepsOnlyTypedAttributes() {
        PlanSummary s = parser.parse(SHOW_JSON);

        assertThat(s.changes()).hasSize(3);   // data source skipped
        ResourceChange vm = s.changes().getFirst();
        assertThat(vm.actions()).containsExactly("update");
        assertThat(vm.before()).containsEntry("ocpus", "1").containsEntry("memory_in_gbs", "6")
                .containsEntry("preserve_boot_volume", "false");
        assertThat(vm.after()).containsEntry("ocpus", "2").containsEntry("shape", "VM.Standard.A1.Flex");
        assertThat(vm.after()).doesNotContainKey("metadata");   // user_data never reaches the model
    }

    @Test
    void summarisesSecurityRulesByProtocolAndPort() {
        ResourceChange sl = parser.parse(SHOW_JSON).changes().get(1);
        assertThat(sl.before()).containsEntry("ingress_tcp_22", "203.0.113.7/32");
        assertThat(sl.after()).containsEntry("ingress_tcp_22", "0.0.0.0/0");
    }

    @Test
    void createHasEmptyBefore() {
        ResourceChange vcn = parser.parse(SHOW_JSON).changes().get(2);
        assertThat(vcn.creates()).isTrue();
        assertThat(vcn.before()).isEmpty();
        assertThat(parser.parse(SHOW_JSON).headline()).isEqualTo("1 to add, 2 to change, 0 to destroy");
    }

    @Test
    void classifiesLockAndStalePlanErrors() {
        assertThat(TerraformCli.classify("Error: Error acquiring the state lock")).startsWith("state_locked");
        assertThat(TerraformCli.classify("Error: Saved plan is stale")).startsWith("stale_plan");
    }
}
