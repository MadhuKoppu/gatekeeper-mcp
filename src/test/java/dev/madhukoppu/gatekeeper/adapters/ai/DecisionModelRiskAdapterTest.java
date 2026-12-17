package dev.madhukoppu.gatekeeper.adapters.ai;

import static org.assertj.core.api.Assertions.assertThat;

import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.ai.decision.DecisionModel;
import org.springframework.ai.decision.DecisionPrompt;
import org.springframework.ai.decision.DecisionResponse;
import org.springframework.ai.decision.answer.YesNoAnswer;

/** The model adapter must turn every kind of model trouble into a failed assessment (fail closed). */
class DecisionModelRiskAdapterTest {

    static DecisionResponse answers(DecisionPrompt p, double costs, double destroys, double risky) {
        return DecisionResponse.builder(p)
                .answer(DecisionModelRiskAdapter.COSTS, YesNoAnswer.builder().probability(costs).build())
                .answer(DecisionModelRiskAdapter.DESTROYS, YesNoAnswer.builder().probability(destroys).build())
                .answer(DecisionModelRiskAdapter.RISKY, YesNoAnswer.builder().probability(risky).build())
                .build();
    }

    static DecisionModelRiskAdapter adapter(DecisionModel m) {
        return new DecisionModelRiskAdapter(m, new SimpleMeterRegistry(), Duration.ofMillis(300), 1);
    }

    @Test
    void mapsProbabilities() {
        RiskAssessment a = adapter(p -> answers(p, 0.1, 0.05, 0.8)).assess("Stop an instance");
        assertThat(a.isFailure()).isFalse();
        assertThat(a.pCostsMoney()).isEqualTo(0.1);
        assertThat(a.pDestroysData()).isEqualTo(0.05);
        assertThat(a.risk()).isEqualTo(0.8);
        assertThat(a.confidence()).isCloseTo(0.6, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void asksAllThreeQuestionsAboutTheGivenText() {
        DecisionPrompt p = DecisionModelRiskAdapter.prompt("some change");
        assertThat(p.getQuestions()).containsOnlyKeys("costs_money", "destroys_data", "risky");
    }

    @Test
    void slowModelTimesOutAndRetriesThenFails() {
        AtomicInteger calls = new AtomicInteger();
        RiskAssessment a = adapter(p -> {
            calls.incrementAndGet();
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return answers(p, 0, 0, 0);
        }).assess("x");
        assertThat(a.isFailure()).isTrue();
        assertThat(a.failure()).startsWith("timeout");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void erroringModelFails() {
        RiskAssessment a = adapter(p -> {
            throw new IllegalStateException("connection refused");
        }).assess("x");
        assertThat(a.isFailure()).isTrue();
    }

    @Test
    void missingAnswerFails() {
        RiskAssessment a = adapter(p -> DecisionResponse.builder(p)
                .answer(DecisionModelRiskAdapter.COSTS, YesNoAnswer.builder().probability(0.1).build()).build()).assess("x");
        assertThat(a.isFailure()).isTrue();
    }
}
