package dev.madhukoppu.gatekeeper.support;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

/**
 * A real Postgres 18 process started from a jar: no Docker, no network. Tests depend on real Postgres behaviour
 * (compare-and-set updates, SKIP LOCKED, UNIQUE constraints, triggers), so an in-memory fake would prove nothing.
 */
public final class EmbeddedDb {

    private static EmbeddedPostgres pg;

    private EmbeddedDb() {
    }

    public static synchronized EmbeddedPostgres get() {
        if (pg == null) {
            try {
                pg = EmbeddedPostgres.builder().start();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    pg.close();
                } catch (IOException ignored) {
                    // shutting down anyway
                }
            }));
        }
        return pg;
    }

    public static String url() {
        return get().getJdbcUrl("postgres", "postgres");
    }

    /** Properties for a Spring context that uses this database and deterministic test settings. */
    public static Map<String, Object> springProperties() {
        return Map.of(
                "spring.datasource.url", url(),
                "spring.datasource.username", "postgres",
                "spring.datasource.password", "",
                "spring.flyway.user", "postgres",
                "spring.flyway.password", "",
                "gatekeeper.adapters.risk", "stub",
                // The background worker is driven by hand in tests.
                "gatekeeper.execution.poll-interval", "1h");
    }
}
