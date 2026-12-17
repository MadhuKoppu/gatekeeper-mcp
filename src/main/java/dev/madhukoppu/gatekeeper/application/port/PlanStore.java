package dev.madhukoppu.gatekeeper.application.port;

import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import java.util.Optional;

public interface PlanStore {

    void save(StoredPlan plan);

    Optional<StoredPlan> find(String hash);
}
