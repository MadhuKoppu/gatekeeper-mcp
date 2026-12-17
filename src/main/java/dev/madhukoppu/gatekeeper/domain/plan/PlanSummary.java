package dev.madhukoppu.gatekeeper.domain.plan;

import java.util.List;

/** Structured description of a Terraform plan. This, not raw plan text, is what rules, model and human see. */
public record PlanSummary(List<ResourceChange> changes) {

    public PlanSummary {
        changes = List.copyOf(changes);
    }

    public List<ResourceChange> effectiveChanges() {
        return changes.stream().filter(c -> !c.isNoOp()).toList();
    }

    public long count(String action) {
        return effectiveChanges().stream().filter(c -> c.actions().contains(action)).count();
    }

    /** One line, for tool results and logs. */
    public String headline() {
        return "%d to add, %d to change, %d to destroy".formatted(count("create"), count("update"), count("delete"));
    }
}
