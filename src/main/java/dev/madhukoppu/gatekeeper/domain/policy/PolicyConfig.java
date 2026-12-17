package dev.madhukoppu.gatekeeper.domain.policy;

import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierLimits;
import java.util.Set;

public record PolicyConfig(FreeTierLimits limits, boolean allowExceedFreeTier, Set<String> freeShapes) {

    public static final Set<String> DEFAULT_FREE_SHAPES = Set.of("VM.Standard.A1.Flex", "VM.Standard.E2.1.Micro");

    public PolicyConfig {
        freeShapes = Set.copyOf(freeShapes);
    }
}
