package dev.madhukoppu.gatekeeper.domain.policy;

import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierUsage;
import dev.madhukoppu.gatekeeper.domain.cloud.Instance;
import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;

/** Everything the rules may look at. {@code plan} is set for apply_plan, {@code target} for power actions. */
public record PolicyInput(Tool tool, PlanSummary plan, Instance target, FreeTierUsage usage) {
}
