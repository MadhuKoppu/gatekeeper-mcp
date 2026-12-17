package dev.madhukoppu.gatekeeper.it;

import static org.assertj.core.api.Assertions.assertThat;

import dev.madhukoppu.gatekeeper.application.GateOutcome;
import dev.madhukoppu.gatekeeper.application.GateOutcome.Status;
import dev.madhukoppu.gatekeeper.application.port.PlanVariables;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.approval.WriteRequest;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyRules;
import dev.madhukoppu.gatekeeper.support.IntegrationTest;
import dev.madhukoppu.gatekeeper.support.StubRisk;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class GatePipelineIT extends IntegrationTest {

    @Autowired MeterRegistry meters;

    @Test
    void highRiskGoesToPendingAndNothingRuns() {
        risk.answer(StubRisk.highRisk());

        GateOutcome out = gate.submit(WriteRequest.power(Tool.STOP_INSTANCE, FIRST_INSTANCE, TESTER));

        assertThat(out.status()).isEqualTo(Status.PENDING_APPROVAL);
        assertThat(out.approvalId()).isNotNull();
        assertThat(out.reason()).isEqualTo("risk_above_threshold");
        assertThat(statusOf(out.approvalId())).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
        assertThat(workload.executionCount()).isZero();
        assertThat(workload.find(FIRST_INSTANCE).orElseThrow().lifecycleState()).isEqualTo("RUNNING");
    }

    @Test
    void lowRiskRunsImmediatelyThroughTheSameExactlyOncePath() {
        risk.answer(StubRisk.lowRisk());

        GateOutcome out = gate.submit(WriteRequest.power(Tool.STOP_INSTANCE, FIRST_INSTANCE, TESTER));

        assertThat(out.status()).isEqualTo(Status.SUCCEEDED);
        assertThat(workload.executionCount()).isEqualTo(1);
        assertThat(executionRows(out.approvalId())).isEqualTo(1);
        assertThat(approvals.find(out.approvalId()).orElseThrow().decidedBy()).isEqualTo("system:auto");
    }

    @Test
    void modelDownFailsClosedToApproval() {
        risk.down();
        double before = meters.counter("gatekeeper.gate.fallback").count();

        GateOutcome out = gate.submit(WriteRequest.power(Tool.START_INSTANCE, FIRST_INSTANCE, TESTER));

        assertThat(out.status()).isEqualTo(Status.PENDING_APPROVAL);
        assertThat(out.reason()).startsWith("model_unavailable");
        assertThat(meters.counter("gatekeeper.gate.fallback").count()).isEqualTo(before + 1);
        assertThat(workload.executionCount()).isZero();
    }

    @Test
    void hardRuleDeniesBeforeTheModelIsEvenAsked() {
        var plan = reads.plan(new PlanVariables(0, null, null, null, null), TESTER);   // delete the only VM

        GateOutcome out = gate.submit(WriteRequest.apply(plan.hash(), TESTER));

        assertThat(out.status()).isEqualTo(Status.DENIED);
        assertThat(out.reason()).isEqualTo(PolicyRules.R1);
        assertThat(risk.calls()).isZero();
        assertThat(workload.executionCount()).isZero();
    }

    @Test
    void exceedingTheFreeTierIsDenied() {
        var plan = reads.plan(new PlanVariables(null, 4.0, 24.0, null, null), TESTER);

        GateOutcome out = gate.submit(WriteRequest.apply(plan.hash(), TESTER));

        assertThat(out.status()).isEqualTo(Status.DENIED);
        assertThat(out.reason()).isEqualTo(PolicyRules.R3);
    }

    @Test
    void invalidInstanceIdIsDeniedNotPassedToTheCloud() {
        GateOutcome out = gate.submit(WriteRequest.power(Tool.STOP_INSTANCE, "i-; rm -rf /", TESTER));
        assertThat(out.status()).isEqualTo(Status.DENIED);
        assertThat(out.reason()).isEqualTo("INVALID_ID");
    }

    @Test
    void everyCallIsAudited() {
        long before = jdbc.sql("SELECT count(*) FROM audit_log").query(Long.class).single();
        risk.answer(StubRisk.highRisk());
        reads.listInstances(TESTER);
        gate.submit(WriteRequest.power(Tool.STOP_INSTANCE, FIRST_INSTANCE, TESTER));
        long after = jdbc.sql("SELECT count(*) FROM audit_log").query(Long.class).single();
        assertThat(after - before).isEqualTo(2);
    }
}
