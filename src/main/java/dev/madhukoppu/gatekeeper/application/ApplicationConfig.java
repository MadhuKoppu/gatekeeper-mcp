package dev.madhukoppu.gatekeeper.application;

import dev.madhukoppu.gatekeeper.domain.cloud.FreeTierLimits;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyConfig;
import dev.madhukoppu.gatekeeper.domain.policy.PolicyRules;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(GatekeeperProperties.class)
public class ApplicationConfig {

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PolicyRules policyRules(GatekeeperProperties props) {
        var p = props.policy();
        return new PolicyRules(new PolicyConfig(new FreeTierLimits(p.freeTierOcpus(), p.freeTierMemoryGb()),
                p.allowExceedFreeTier(), p.freeShapes()));
    }
}
