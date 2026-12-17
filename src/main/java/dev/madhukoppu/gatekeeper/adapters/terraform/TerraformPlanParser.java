package dev.madhukoppu.gatekeeper.adapters.terraform;

import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;
import dev.madhukoppu.gatekeeper.domain.plan.ResourceChange;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads {@code terraform show -json <planfile>} and keeps only the typed attributes the rules and the model need.
 * Everything else in the plan (including any free text a resource carries) is dropped here.
 */
public final class TerraformPlanParser {

    private final JsonMapper json;

    public TerraformPlanParser(JsonMapper json) {
        this.json = json;
    }

    public PlanSummary parse(String showJson) {
        JsonNode root = json.readTree(showJson);
        List<ResourceChange> changes = new ArrayList<>();
        for (JsonNode rc : root.path("resource_changes")) {
            if (!"managed".equals(rc.path("mode").asString("managed"))) {
                continue;
            }
            String type = rc.path("type").asString();
            List<String> actions = new ArrayList<>();
            rc.path("change").path("actions").forEach(a -> actions.add(a.asString()));
            changes.add(new ResourceChange(rc.path("address").asString(), type, actions,
                    attrs(type, rc.path("change").path("before")), attrs(type, rc.path("change").path("after"))));
        }
        return new PlanSummary(changes);
    }

    static Map<String, String> attrs(String type, JsonNode n) {
        Map<String, String> m = new LinkedHashMap<>();
        if (n == null || n.isNull() || n.isMissingNode()) {
            return m;
        }
        switch (type) {
            case "oci_core_instance" -> {
                put(m, "shape", n.path("shape"));
                JsonNode sc = n.path("shape_config").path(0);
                put(m, "ocpus", sc.path("ocpus"));
                put(m, "memory_in_gbs", sc.path("memory_in_gbs"));
                put(m, "display_name", n.path("display_name"));
                put(m, "preserve_boot_volume", n.path("preserve_boot_volume"));
            }
            case "oci_core_security_list" -> {
                for (JsonNode rule : n.path("ingress_security_rules")) {
                    JsonNode tcp = rule.path("tcp_options").path(0);
                    String port = tcp.isMissingNode() ? "all" : tcp.path("min").asString("?");
                    String proto = "6".equals(rule.path("protocol").asString()) ? "tcp" : "proto" + rule.path("protocol").asString();
                    m.merge("ingress_" + proto + "_" + port, rule.path("source").asString(), (a, b) -> a + "," + b);
                }
            }
            default -> put(m, "display_name", n.path("display_name"));
        }
        return m;
    }

    private static void put(Map<String, String> m, String key, JsonNode v) {
        if (v != null && !v.isMissingNode() && !v.isNull()) {
            m.put(key, v.asString());
        }
    }
}
