package dev.madhukoppu.gatekeeper.adapters.ai;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Ollama down is DEGRADED, not DOWN: the gate still works, it just sends everything to a human.
 */
@Component("decisionModel")
@ConditionalOnProperty(name = "gatekeeper.adapters.risk", havingValue = "decision-model")
public class OllamaHealthIndicator implements HealthIndicator {

    static final Status DEGRADED = new Status("DEGRADED", "decision model unreachable; writes fail closed to approval");

    private final RestClient client;

    public OllamaHealthIndicator(@Value("${spring.ai.ollama.base-url:http://localhost:11434}") String baseUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public Health health() {
        try {
            client.get().uri("/api/version").retrieve().toBodilessEntity();
            return Health.up().build();
        } catch (RuntimeException e) {
            return Health.status(DEGRADED).build();
        }
    }
}
