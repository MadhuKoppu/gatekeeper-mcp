package dev.madhukoppu.gatekeeper.domain;

/** Every MCP tool the server exposes. Writes go through the gate; reads do not. */
public enum Tool {
    LIST_INSTANCES("list_instances", false),
    FREE_TIER_USAGE("free_tier_usage", false),
    TERRAFORM_PLAN("terraform_plan", false),
    APPROVAL_STATUS("approval_status", false),
    APPLY_PLAN("apply_plan", true),
    STOP_INSTANCE("stop_instance", true),
    START_INSTANCE("start_instance", true);

    private final String mcpName;
    private final boolean write;

    Tool(String mcpName, boolean write) {
        this.mcpName = mcpName;
        this.write = write;
    }

    public String mcpName() {
        return mcpName;
    }

    public boolean isWrite() {
        return write;
    }

    public static Tool fromMcpName(String name) {
        for (Tool t : values()) {
            if (t.mcpName.equals(name)) {
                return t;
            }
        }
        throw new IllegalArgumentException("unknown tool: " + name);
    }
}
