package dev.madhukoppu.gatekeeper.adapters.persistence;

import dev.madhukoppu.gatekeeper.application.port.PlanStore;
import dev.madhukoppu.gatekeeper.domain.plan.PlanSummary;
import dev.madhukoppu.gatekeeper.domain.plan.StoredPlan;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class JdbcPlanStore implements PlanStore {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public JdbcPlanStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public void save(StoredPlan p) {
        jdbc.sql("INSERT INTO plans (plan_hash, plan_bytes, summary, created_by, created_at) "
                        + "VALUES (:h, :b, CAST(:s AS jsonb), :by, :at) ON CONFLICT (plan_hash) DO NOTHING")
                .param("h", p.hash())
                .param("b", p.bytes())
                .param("s", json.writeValueAsString(p.summary()))
                .param("by", p.createdBy())
                .param("at", JdbcApprovalRepository.ts(p.createdAt()))
                .update();
    }

    @Override
    public Optional<StoredPlan> find(String hash) {
        if (hash == null || !hash.matches("^[0-9a-f]{64}$")) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT plan_hash, plan_bytes, summary::text AS summary, created_by, created_at FROM plans WHERE plan_hash = :h")
                .param("h", hash)
                .query((rs, n) -> new StoredPlan(rs.getString("plan_hash").trim(), rs.getBytes("plan_bytes"),
                        json.readValue(rs.getString("summary"), PlanSummary.class), rs.getString("created_by"),
                        rs.getTimestamp("created_at").toInstant()))
                .optional();
    }
}
