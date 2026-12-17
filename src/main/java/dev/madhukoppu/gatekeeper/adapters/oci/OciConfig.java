package dev.madhukoppu.gatekeeper.adapters.oci;

import com.oracle.bmc.ClientConfiguration;
import com.oracle.bmc.Region;
import com.oracle.bmc.auth.BasicAuthenticationDetailsProvider;
import com.oracle.bmc.auth.ConfigFileAuthenticationDetailsProvider;
import com.oracle.bmc.auth.InstancePrincipalsAuthenticationDetailsProvider;
import com.oracle.bmc.core.ComputeClient;
import com.oracle.bmc.retrier.RetryConfiguration;
import com.oracle.bmc.waiter.ExponentialBackoffDelayStrategy;
import com.oracle.bmc.waiter.MaxAttemptsTerminationStrategy;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OCI client wiring. Instance principals by default (ADR 0004): the VM authenticates as itself, no key file.
 * Timeouts and a bounded exponential-backoff retry on every call.
 */
@Configuration
@ConditionalOnProperty(name = "gatekeeper.mode", havingValue = "real")
public class OciConfig {

    @Bean(destroyMethod = "close")
    ComputeClient computeClient(@Value("${gatekeeper.oci.auth}") String auth,
                                @Value("${gatekeeper.oci.region:}") String region,
                                @Value("${gatekeeper.oci.config-profile:DEFAULT}") String profile) throws IOException {
        BasicAuthenticationDetailsProvider provider = "config".equalsIgnoreCase(auth)
                ? new ConfigFileAuthenticationDetailsProvider(profile)
                : InstancePrincipalsAuthenticationDetailsProvider.builder().build();

        ClientConfiguration cfg = ClientConfiguration.builder()
                .connectionTimeoutMillis(5_000)
                .readTimeoutMillis(10_000)
                .retryConfiguration(RetryConfiguration.builder()
                        .terminationStrategy(new MaxAttemptsTerminationStrategy(3))
                        .delayStrategy(new ExponentialBackoffDelayStrategy(10_000))
                        .build())
                .build();

        ComputeClient.Builder b = ComputeClient.builder().configuration(cfg);
        if (!region.isBlank()) {
            b.region(Region.fromRegionCodeOrId(region));
        }
        return b.build(provider);
    }
}
