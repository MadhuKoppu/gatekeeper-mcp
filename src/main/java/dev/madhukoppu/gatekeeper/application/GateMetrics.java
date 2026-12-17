package dev.madhukoppu.gatekeeper.application;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class GateMetrics {

    private final MeterRegistry registry;
    private final Counter fallback;

    public GateMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.fallback = Counter.builder("gatekeeper.gate.fallback")
                .description("Model unavailable or unparsable, routed to human approval")
                .register(registry);
    }

    public void decision(String outcome) {
        Counter.builder("gatekeeper.gate.decisions").tag("outcome", outcome).register(registry).increment();
    }

    public void fallback() {
        fallback.increment();
    }

    public void execution(String status) {
        Counter.builder("gatekeeper.executions").tag("status", status).register(registry).increment();
    }
}
