package dev.madhukoppu.gatekeeper.application.port;

import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;

/** Asks a decision model about a change. Must never throw: on any problem return RiskAssessment.failed(..). */
public interface RiskPort {

    /** @param description structured, sanitised description of the change (see ModelInputFormatter) */
    RiskAssessment assess(String description);
}
