package dev.madhukoppu.gatekeeper.domain.risk;

/**
 * What the decision model said. Probabilities are P(yes). {@code failure} is non-null when the model
 * could not be asked (timeout, error); such an assessment always routes to a human.
 */
public record RiskAssessment(double pCostsMoney, double pDestroysData, double risk, double confidence, String failure) {

    public static RiskAssessment of(double pCostsMoney, double pDestroysData, double risk) {
        double conf = Math.min(certainty(pCostsMoney), Math.min(certainty(pDestroysData), certainty(risk)));
        return new RiskAssessment(pCostsMoney, pDestroysData, risk, conf, null);
    }

    public static RiskAssessment failed(String reason) {
        return new RiskAssessment(Double.NaN, Double.NaN, Double.NaN, 0.0, reason);
    }

    public boolean isFailure() {
        return failure != null;
    }

    /**
     * Yes/no answers carry only a probability. Distance from 0.5 is how sure the model is:
     * 0.5 means a coin flip (certainty 0), 0.0 or 1.0 means fully sure (certainty 1).
     */
    static double certainty(double p) {
        return Math.abs(p - 0.5) * 2;
    }
}
