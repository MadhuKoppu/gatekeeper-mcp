package dev.madhukoppu.gatekeeper.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.madhukoppu.gatekeeper.application.GateOutcome;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.approval.WriteRequest;
import dev.madhukoppu.gatekeeper.support.IntegrationTest;
import dev.madhukoppu.gatekeeper.support.StubRisk;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Two doors, two credentials: the agent's key opens /mcp and nothing else. */
@AutoConfigureMockMvc
class ApproverSecurityIT extends IntegrationTest {

    static final String AGENT_KEY = "dev-agent-key";

    @Autowired MockMvc mvc;
    UUID pending;

    @BeforeEach
    void pendingApproval() {
        risk.answer(StubRisk.highRisk());
        GateOutcome out = gate.submit(WriteRequest.power(Tool.STOP_INSTANCE, FIRST_INSTANCE, TESTER));
        pending = out.approvalId();
    }

    @Test
    void agentCredentialCannotApprove() throws Exception {
        mvc.perform(post("/approvals/{id}/approve", pending).header("X-API-Key", AGENT_KEY).with(csrf()))
           .andExpect(status().isForbidden());
        mvc.perform(post("/approvals/{id}/approve", pending).header("Authorization", "Bearer " + AGENT_KEY).with(csrf()))
           .andExpect(status().isForbidden());

        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
    }

    @Test
    void agentCredentialCannotEvenSeeTheApprovalPage() throws Exception {
        mvc.perform(get("/approvals").header("X-API-Key", AGENT_KEY)).andExpect(status().isForbidden());
    }

    @Test
    void agentCredentialCannotFlipKillSwitches() throws Exception {
        mvc.perform(post("/approvals/switches/stop_instance").param("enabled", "true")
                        .header("X-API-Key", AGENT_KEY).with(csrf()))
           .andExpect(status().isForbidden());
    }

    @Test
    void anonymousIsSentToLoginAndNothingChanges() throws Exception {
        mvc.perform(post("/approvals/{id}/approve", pending).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
    }

    @Test
    void approverWithoutCsrfTokenIsRejected() throws Exception {
        mvc.perform(post("/approvals/{id}/approve", pending).with(user("approver").roles("APPROVER")))
           .andExpect(status().isForbidden());
        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.PENDING_APPROVAL);
    }

    @Test
    void approverCanApprove() throws Exception {
        mvc.perform(post("/approvals/{id}/approve", pending).with(user("approver").roles("APPROVER")).with(csrf()))
           .andExpect(status().is3xxRedirection());
        assertThat(statusOf(pending)).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    void approverCanLogInWithTheirOwnPassword() throws Exception {
        mvc.perform(formLogin("/login").user("approver").password("dev-approver")).andExpect(authenticated());
    }

    @Test
    void approvalPageRendersForTheApprover() throws Exception {
        mvc.perform(get("/approvals").with(user("approver").roles("APPROVER"))).andExpect(status().isOk());
    }

    @Test
    void mcpEndpointNeedsTheApiKey() throws Exception {
        mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/mcp").header("X-API-Key", "wrong").contentType(MediaType.APPLICATION_JSON).content("{}"))
           .andExpect(status().isUnauthorized());
    }

    @Test
    void approverSessionDoesNotOpenTheMcpDoor() throws Exception {
        mvc.perform(post("/mcp").with(user("approver").roles("APPROVER")).contentType(MediaType.APPLICATION_JSON).content("{}"))
           .andExpect(status().isForbidden());
    }

    @Test
    void everythingElseIsDeniedButHealthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/env")).andExpect(status().isForbidden());
    }
}
