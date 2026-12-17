package dev.madhukoppu.gatekeeper.domain.risk;

public record Routing(boolean needsApproval, String reason) {

    public static Routing auto() {
        return new Routing(false, "low_risk");
    }

    public static Routing approval(String reason) {
        return new Routing(true, reason);
    }
}
