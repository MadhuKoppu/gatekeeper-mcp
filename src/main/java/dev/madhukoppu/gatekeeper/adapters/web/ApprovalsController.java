package dev.madhukoppu.gatekeeper.adapters.web;

import dev.madhukoppu.gatekeeper.application.ApprovalService;
import dev.madhukoppu.gatekeeper.domain.Tool;
import java.security.Principal;
import java.util.UUID;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class ApprovalsController {

    private final ApprovalService approvals;

    public ApprovalsController(ApprovalService approvals) {
        this.approvals = approvals;
    }

    @GetMapping("/")
    String root() {
        return "redirect:/approvals";
    }

    @GetMapping("/approvals")
    String list(Model model, Principal principal) {
        model.addAttribute("pending", approvals.pending().stream().map(a -> new PendingRow(a, approvals.planFor(a).orElse(null))).toList());
        model.addAttribute("recent", approvals.recent());
        model.addAttribute("switches", approvals.switches());
        model.addAttribute("user", principal.getName());
        return "approvals";
    }

    @PostMapping("/approvals/{id}/approve")
    String approve(@PathVariable UUID id, Principal principal, RedirectAttributes flash) {
        boolean ok = approvals.approve(id, "human:" + principal.getName());
        flash.addFlashAttribute("message", ok ? "Approved " + id + ". It will run within a few seconds."
                : "Not approved: " + id + " is no longer pending (already decided or expired).");
        return "redirect:/approvals";
    }

    @PostMapping("/approvals/{id}/reject")
    String reject(@PathVariable UUID id, Principal principal, RedirectAttributes flash) {
        boolean ok = approvals.reject(id, "human:" + principal.getName());
        flash.addFlashAttribute("message", ok ? "Rejected " + id : "Not rejected: " + id + " is no longer pending.");
        return "redirect:/approvals";
    }

    @PostMapping("/approvals/switches/{tool}")
    String toggle(@PathVariable String tool, @RequestParam boolean enabled, Principal principal, RedirectAttributes flash) {
        Tool t = Tool.fromMcpName(tool);
        approvals.setSwitch(t, enabled, "human:" + principal.getName());
        flash.addFlashAttribute("message", t.mcpName() + (enabled ? " enabled" : " disabled"));
        return "redirect:/approvals";
    }

    public record PendingRow(dev.madhukoppu.gatekeeper.domain.approval.Approval approval,
                             dev.madhukoppu.gatekeeper.domain.plan.PlanSummary plan) {
    }
}
