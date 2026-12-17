package dev.madhukoppu.gatekeeper.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.madhukoppu.gatekeeper.domain.risk.GateThresholds;
import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import dev.madhukoppu.gatekeeper.domain.risk.Router;
import org.junit.jupiter.api.Test;

class RouterTest {

    final GateThresholds t = GateThresholds.DEFAULT;

    @Test
    void lowRiskAndConfidentRunsAutomatically() {
        assertThat(Router.route(RiskAssessment.of(0.02, 0.02, 0.05), t).needsApproval()).isFalse();
    }

    @Test
    void highRiskNeedsApproval() {
        var r = Router.route(RiskAssessment.of(0.02, 0.02, 0.62), t);
        assertThat(r.needsApproval()).isTrue();
        assertThat(r.reason()).isEqualTo("risk_above_threshold");
    }

    @Test
    void costsMoneyNeedsApprovalEvenWhenRiskIsLow() {
        var r = Router.route(RiskAssessment.of(0.70, 0.02, 0.05), t);
        assertThat(r.needsApproval()).isTrue();
        assertThat(r.reason()).isEqualTo("costs_money");
    }

    @Test
    void destroysDataNeedsApprovalEvenWhenRiskIsLow() {
        assertThat(Router.route(RiskAssessment.of(0.02, 0.60, 0.05), t).reason()).isEqualTo("destroys_data");
    }

    @Test
    void lowRiskButUnsureNeedsApproval() {
        // 0.30 risk is under the 0.40 threshold, but 0.30 is close to a coin flip: certainty 0.40 < 0.70.
        var r = Router.route(RiskAssessment.of(0.02, 0.02, 0.30), t);
        assertThat(r.needsApproval()).isTrue();
        assertThat(r.reason()).isEqualTo("low_confidence");
    }

    @Test
    void modelFailureFailsClosed() {
        var r = Router.route(RiskAssessment.failed("timeout"), t);
        assertThat(r.needsApproval()).isTrue();
        assertThat(r.reason()).startsWith("model_unavailable");
    }

    @Test
    void missingAssessmentFailsClosed() {
        assertThat(Router.route(null, t).needsApproval()).isTrue();
    }

    @Test
    void certaintyIsDistanceFromACoinFlip() {
        assertThat(RiskAssessment.of(0.5, 0.0, 1.0).confidence()).isEqualTo(0.0);
        assertThat(RiskAssessment.of(0.0, 1.0, 0.0).confidence()).isEqualTo(1.0);
    }
}
