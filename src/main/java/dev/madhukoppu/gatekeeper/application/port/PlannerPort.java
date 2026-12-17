package dev.madhukoppu.gatekeeper.application.port;

import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;

/** Produces a Terraform plan file for the managed workload, from a small set of allowed variables. */
public interface PlannerPort {

    PlanResult plan(PlanVariables variables);

    record PlanResult(byte[] planBytes, PlanSummary summary) {
    }
}
