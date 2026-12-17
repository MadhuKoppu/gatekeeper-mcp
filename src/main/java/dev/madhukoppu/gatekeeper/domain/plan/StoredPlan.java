package dev.madhukoppu.gatekeeper.domain.plan;

import dev.madhukoppu.gatekeeper.domain.Hashing;
import java.time.Instant;

/** The exact plan file bytes, addressed by their SHA-256. */
public record StoredPlan(String hash, byte[] bytes, PlanSummary summary, String createdBy, Instant createdAt) {

    /** True if the bytes still hash to the hash we approved (time-of-check vs time-of-use guard). */
    public boolean integrityOk() {
        return Hashing.sha256Hex(bytes).equals(hash);
    }
}
