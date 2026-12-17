package dev.madhukoppu.gatekeeper.it;

import static org.assertj.core.api.Assertions.assertThat;

import dev.madhukoppu.gatekeeper.application.GateOutcome;
import dev.madhukoppu.gatekeeper.application.GateOutcome.Status;
import dev.madhukoppu.gatekeeper.application.port.PlanVariables;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.approval.WriteRequest;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import dev.madhukoppu.gatekeeper.support.IntegrationTest;
import dev.madhukoppu.gatekeeper.support.StubRisk;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class PlanHashIT extends IntegrationTest {

    @Test
    void unknownPlanHashIsDenied() {
        GateOutcome out = gate.submit(WriteRequest.apply("ab".repeat(32), TESTER));
        assertThat(out.status()).isEqualTo(Status.DENIED);
        assertThat(out.reason()).isEqualTo("UNKNOWN_PLAN");
    }

    @Test
    void tamperedPlanBytesAreRejectedAtExecution() {
        risk.answer(StubRisk.highRisk());
        StoredPlan plan = reads.plan(new PlanVariables(null, 2.0, 12.0, null, null), TESTER);
        GateOutcome out = gate.submit(WriteRequest.apply(plan.hash(), TESTER));
        approvals.approve(out.approvalId(), "human:test");

        // Someone swaps the plan after the human approved it.
        String evil = new String(plan.bytes(), StandardCharsets.UTF_8).replace("\"instance_count\":1", "\"instance_count\":0");
        jdbc.sql("UPDATE plans SET plan_bytes = :b WHERE plan_hash = :h")
                .param("b", evil.getBytes(StandardCharsets.UTF_8)).param("h", plan.hash()).update();

        execution.drainApproved();

        assertThat(statusOf(out.approvalId())).isEqualTo(ApprovalStatus.FAILED);
        assertThat(approvals.find(out.approvalId()).orElseThrow().outcome()).startsWith("hash_mismatch");
        assertThat(workload.executionCount()).isZero();
        assertThat(workload.instances()).hasSize(1);
    }

    @Test
    void onlyTheApprovedPlanRunsNotALaterOne() {
        risk.answer(StubRisk.highRisk());
        StoredPlan approved = reads.plan(new PlanVariables(null, 2.0, 12.0, null, null), TESTER);
        GateOutcome out = gate.submit(WriteRequest.apply(approved.hash(), TESTER));
        reads.plan(new PlanVariables(null, 1.0, 8.0, "other", null), TESTER);   // a newer, different plan exists

        approvals.approve(out.approvalId(), "human:test");
        execution.drainApproved();

        assertThat(statusOf(out.approvalId())).isEqualTo(ApprovalStatus.SUCCEEDED);
        var vm = workload.instances().getFirst();
        assertThat(vm.ocpus()).isEqualTo(2.0);
        assertThat(vm.memoryGb()).isEqualTo(12.0);
        assertThat(vm.displayName()).startsWith("web");
    }
}
