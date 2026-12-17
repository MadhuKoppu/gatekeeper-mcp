package dev.madhukoppu.gatekeeper.domain.risk;

/**
 * Turns a model assessment into "run now" or "ask a human". Every branch except the last one asks a human,
 * so a new or unexpected case fails closed.
 */
public final class Router {

    private Router() {
    }

    public static Routing route(RiskAssessment a, GateThresholds t) {
        if (a == null || a.isFailure()) {
            return Routing.approval("model_unavailable" + (a == null ? "" : ": " + a.failure()));
        }
        if (Double.isNaN(a.risk()) || Double.isNaN(a.pCostsMoney()) || Double.isNaN(a.pDestroysData())) {
            return Routing.approval("model_unparsable");
        }
        if (a.pDestroysData() >= t.yesThreshold()) {
            return Routing.approval("destroys_data");
        }
        if (a.pCostsMoney() >= t.yesThreshold()) {
            return Routing.approval("costs_money");
        }
        if (a.risk() >= t.riskThreshold()) {
            return Routing.approval("risk_above_threshold");
        }
        if (a.confidence() < t.confidenceFloor()) {
            return Routing.approval("low_confidence");
        }
        return Routing.auto();
    }
}
