package dev.madhukoppu.gatekeeper.application;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("gatekeeper")
public record GatekeeperProperties(
        @DefaultValue Gate gate,
        @DefaultValue Policy policy,
        @DefaultValue Execution execution,
        @DefaultValue Mcp mcp,
        @DefaultValue Approver approver,
        @DefaultValue Tools tools) {

    public record Gate(
            @DefaultValue("0.40") double riskThreshold,
            @DefaultValue("0.70") double confidenceFloor,
            @DefaultValue("0.50") double yesThreshold,
            @DefaultValue("24h") Duration approvalTtl) {
    }

    public record Policy(
            @DefaultValue("2") double freeTierOcpus,
            @DefaultValue("12") double freeTierMemoryGb,
            @DefaultValue("false") boolean allowExceedFreeTier,
            @DefaultValue({"VM.Standard.A1.Flex", "VM.Standard.E2.1.Micro"}) Set<String> freeShapes) {
    }

    public record Execution(
            @DefaultValue("2s") Duration pollInterval,
            @DefaultValue("60s") Duration autoGrace,
            @DefaultValue("2m") Duration powerLease,
            @DefaultValue("30m") Duration applyLease,
            @DefaultValue("true") boolean reconcileOnStartup) {
    }

    /** API keys for MCP clients: name -> SHA-256 hex of the key. The name is recorded as the audit actor. */
    public record Mcp(@DefaultValue Map<String, String> apiKeys) {
    }

    /** The human approver. passwordHash uses Spring's {id} format, e.g. {bcrypt}$2a$10$... */
    public record Approver(@DefaultValue("approver") String username, String passwordHash) {
    }

    /** Tools disabled at first start. After that, the kill switches in the database win. */
    public record Tools(@DefaultValue List<String> disabled) {
    }
}
