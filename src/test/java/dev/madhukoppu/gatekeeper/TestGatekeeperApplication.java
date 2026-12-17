package dev.madhukoppu.gatekeeper;

import dev.madhukoppu.gatekeeper.support.EmbeddedDb;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.SpringApplication;

/**
 * Local demo without Docker: embedded Postgres + MODE=mock. Run with {@code ./mvnw spring-boot:test-run}.
 * Data lives only as long as the process.
 */
public class TestGatekeeperApplication {

    public static void main(String[] args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--spring.datasource.url=" + EmbeddedDb.url());
        all.add("--spring.datasource.username=postgres");
        all.add("--spring.datasource.password=");
        all.add("--spring.flyway.user=postgres");
        all.add("--spring.flyway.password=");
        SpringApplication.from(GatekeeperApplication::main).run(all.toArray(String[]::new));
    }
}
