package dev.madhukoppu.gatekeeper.adapters.mock;

import dev.madhukoppu.gatekeeper.application.port.RiskPort;
import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic stand-in for the decision model, so demos and tests need no Ollama. It reads the same sanitised
 * description the real model gets. {@code gatekeeper.mock.risk-mode=down} simulates an unreachable model.
 */
@Component
@ConditionalOnProperty(name = "gatekeeper.adapters.risk", havingValue = "mock", matchIfMissing = true)
public class MockRiskAdapter implements RiskPort {

    private final String mode;

    public MockRiskAdapter(@Value("${gatekeeper.mock.risk-mode:heuristic}") String mode) {
        this.mode = mode;
    }

    @Override
    public RiskAssessment assess(String d) {
        if ("down".equals(mode)) {
            return RiskAssessment.failed("mock model is down");
        }
        if (d.contains("ingress_tcp_22=\"0.0.0.0/0\"")) {
            return RiskAssessment.of(0.03, 0.02, 0.93);         // SSH open to the world
        }
        if (d.contains("DELETE")) {
            return RiskAssessment.of(0.02, 0.85, 0.90);
        }
        if (d.startsWith("Stop ")) {
            return RiskAssessment.of(0.02, 0.03, 0.55);         // could cause an outage
        }
        if (d.startsWith("Start ")) {
            return RiskAssessment.of(0.04, 0.01, 0.06);
        }
        if (d.contains("CREATE")) {
            return RiskAssessment.of(0.35, 0.02, 0.30);         // unsure about cost -> low confidence
        }
        return RiskAssessment.of(0.03, 0.02, 0.07);             // small in-place update
    }
}
