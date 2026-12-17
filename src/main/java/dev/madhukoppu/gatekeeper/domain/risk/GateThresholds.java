package dev.madhukoppu.gatekeeper.domain.risk;

/** Decision point 2 from the design: risk >= 0.40 or confidence < 0.70 needs a human. */
public record GateThresholds(double riskThreshold, double confidenceFloor, double yesThreshold) {

    public static final GateThresholds DEFAULT = new GateThresholds(0.40, 0.70, 0.50);
}
