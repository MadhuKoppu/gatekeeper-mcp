package dev.madhukoppu.gatekeeper.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.madhukoppu.gatekeeper.application.GateOutcome;
import dev.madhukoppu.gatekeeper.application.GateOutcome.Status;
import dev.madhukoppu.gatekeeper.application.ReadService.ToolDisabledException;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.approval.WriteRequest;
import dev.madhukoppu.gatekeeper.support.IntegrationTest;
import dev.madhukoppu.gatekeeper.support.StubRisk;
import org.junit.jupiter.api.Test;

class KillSwitchIT extends IntegrationTest {

    @Test
    void disabledWriteToolIsDeniedBeforeAnythingElse() {
        switches.set(Tool.STOP_INSTANCE, false, "human:test");

        GateOutcome out = gate.submit(WriteRequest.power(Tool.STOP_INSTANCE, FIRST_INSTANCE, TESTER));

        assertThat(out.status()).isEqualTo(Status.DENIED);
        assertThat(out.reason()).isEqualTo("KILL_SWITCH");
        assertThat(risk.calls()).isZero();
        assertThat(workload.executionCount()).isZero();
    }

    @Test
    void otherToolsKeepWorking() {
        switches.set(Tool.STOP_INSTANCE, false, "human:test");
        GateOutcome out = gate.submit(WriteRequest.power(Tool.START_INSTANCE, FIRST_INSTANCE, TESTER));
        assertThat(out.status()).isEqualTo(Status.SUCCEEDED);
    }

    @Test
    void disabledReadToolThrows() {
        switches.set(Tool.LIST_INSTANCES, false, "human:test");
        assertThatThrownBy(() -> reads.listInstances(TESTER)).isInstanceOf(ToolDisabledException.class);
    }

    @Test
    void switchFlippedAfterApprovalStillBlocksExecution() {
        risk.answer(StubRisk.highRisk());
        GateOutcome out = gate.submit(WriteRequest.power(Tool.STOP_INSTANCE, FIRST_INSTANCE, TESTER));
        approvals.approve(out.approvalId(), "human:test");

        switches.set(Tool.STOP_INSTANCE, false, "human:test");
        execution.drainApproved();

        assertThat(statusOf(out.approvalId())).isEqualTo(ApprovalStatus.FAILED);
        assertThat(approvals.find(out.approvalId()).orElseThrow().outcome()).startsWith("kill_switch");
        assertThat(workload.executionCount()).isZero();
    }
}
