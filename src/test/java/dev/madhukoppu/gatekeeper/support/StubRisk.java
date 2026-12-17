package dev.madhukoppu.gatekeeper.support;

import dev.madhukoppu.gatekeeper.application.port.RiskPort;
import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** A RiskPort the test controls: fixed answers, or throw like a dead model. Counts calls. */
public class StubRisk implements RiskPort {

    private volatile Supplier<RiskAssessment> behaviour = StubRisk::lowRisk;
    private final AtomicInteger calls = new AtomicInteger();

    public static RiskAssessment lowRisk() {
        return RiskAssessment.of(0.02, 0.02, 0.05);
    }

    public static RiskAssessment highRisk() {
        return RiskAssessment.of(0.03, 0.02, 0.90);
    }

    public void answer(RiskAssessment a) {
        behaviour = () -> a;
    }

    public void down() {
        behaviour = () -> {
            throw new IllegalStateException("connection refused");
        };
    }

    public void reset() {
        behaviour = StubRisk::lowRisk;
        calls.set(0);
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public RiskAssessment assess(String description) {
        calls.incrementAndGet();
        return behaviour.get();
    }
}
