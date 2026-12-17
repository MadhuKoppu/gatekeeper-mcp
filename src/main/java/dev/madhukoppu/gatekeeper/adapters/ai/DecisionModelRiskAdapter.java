package dev.madhukoppu.gatekeeper.adapters.ai;

import dev.madhukoppu.gatekeeper.application.port.RiskPort;
import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.ai.decision.DecisionPrompt;
import org.springframework.ai.decision.DecisionResponse;
import org.springframework.ai.decision.question.YesNoQuestion;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * RiskPort backed by a Spring AI DecisionModel (Ollama d1-omni:600m by default). Three yes/no questions, each
 * answered with a probability. Hard timeout and bounded retries; any failure returns a failed assessment so
 * the gate fails closed.
 */
@Component
@ConditionalOnProperty(name = "gatekeeper.adapters.risk", havingValue = "decision-model")
public class DecisionModelRiskAdapter implements RiskPort {

    static final String COSTS = "costs_money";
    static final String DESTROYS = "destroys_data";
    static final String RISKY = "risky";

    private static final Logger log = LoggerFactory.getLogger(DecisionModelRiskAdapter.class);

    private final DecisionModel model;
    private final Duration timeout;
    private final int retries;
    private final Timer latency;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public DecisionModelRiskAdapter(DecisionModel model, MeterRegistry registry,
                                    @Value("${gatekeeper.risk.timeout:3s}") Duration timeout,
                                    @Value("${gatekeeper.risk.retries:1}") int retries) {
        this.model = model;
        this.timeout = timeout;
        this.retries = retries;
        this.latency = Timer.builder("gatekeeper.model.latency").register(registry);
    }

    static DecisionPrompt prompt(String description) {
        return DecisionPrompt.builder()
                .text(description)
                .question(COSTS, YesNoQuestion.builder()
                        .text("Will this change create or enlarge resources billed beyond Oracle Cloud's Always Free tier?")
                        .whenYes("It adds paid resources or grows usage past free limits")
                        .whenNo("It stays within Always Free resources or changes nothing billable")
                        .build())
                .question(DESTROYS, YesNoQuestion.builder()
                        .text("Can this change delete or permanently lose stored data, disks or volumes?")
                        .whenYes("Data, disks, volumes or buckets could be deleted or lost")
                        .whenNo("No stored data is deleted")
                        .build())
                .question(RISKY, YesNoQuestion.builder()
                        .text("Should a human review this change before it is applied, because it could cause an outage, a security exposure or unexpected cost?")
                        .whenYes("It could break a running service, expose it to the internet, or surprise the owner")
                        .whenNo("It is a routine, low-impact change")
                        .build())
                .build();
    }

    @Override
    public RiskAssessment assess(String description) {
        DecisionPrompt prompt = prompt(description);
        String lastError = "unknown";
        for (int attempt = 0; attempt <= retries; attempt++) {
            CompletableFuture<DecisionResponse> f = CompletableFuture.supplyAsync(() -> model.call(prompt), executor);
            long start = System.nanoTime();
            try {
                DecisionResponse r = f.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                latency.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
                for (String q : new String[] {COSTS, DESTROYS, RISKY}) {
                    if (!r.hasAnswer(q) || r.isRefused(q)) {
                        return RiskAssessment.failed("model gave no answer for " + q);
                    }
                }
                return RiskAssessment.of(r.getYesNo(COSTS).getProbability(), r.getYesNo(DESTROYS).getProbability(),
                        r.getYesNo(RISKY).getProbability());
            } catch (TimeoutException e) {
                f.cancel(true);
                lastError = "timeout after " + timeout.toMillis() + "ms";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return RiskAssessment.failed("interrupted");
            } catch (Exception e) {
                lastError = (e.getCause() != null ? e.getCause() : e).getClass().getSimpleName();
            }
            log.warn("decision model attempt {} failed: {}", attempt + 1, lastError);
        }
        return RiskAssessment.failed(lastError);
    }
}
