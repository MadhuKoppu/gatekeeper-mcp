package dev.madhukoppu.gatekeeper.adapters.persistence;

import dev.madhukoppu.gatekeeper.application.port.AuditLog;
import dev.madhukoppu.gatekeeper.domain.Hashing;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry;
import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Append-only, hash-chained audit log. An advisory lock serialises appends so each row links to exactly one
 * predecessor; editing or deleting any row breaks every hash after it.
 */
@Repository
public class JdbcAuditLog implements AuditLog {

    static final String GENESIS = "0".repeat(64);
    private static final long LOCK_KEY = 0x6761746bL; // "gatk"

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    public JdbcAuditLog(JdbcClient jdbc, TransactionTemplate tx, Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
    }

    @Override
    public void append(AuditEntry e) {
        tx.executeWithoutResult(s -> {
            jdbc.sql("SELECT pg_advisory_xact_lock(:k)").param("k", LOCK_KEY).query(Object.class).optional();
            String prev = jdbc.sql("SELECT row_hash FROM audit_log ORDER BY id DESC LIMIT 1")
                    .query(String.class).optional().orElse(GENESIS);
            Instant ts = clock.instant().truncatedTo(ChronoUnit.MICROS);
            RiskAssessment r = e.risk();
            Double risk = r == null || r.isFailure() ? null : r.risk();
            Double pc = r == null || r.isFailure() ? null : r.pCostsMoney();
            Double pd = r == null || r.isFailure() ? null : r.pDestroysData();
            Double conf = r == null ? null : r.confidence();
            String rowHash = Hashing.sha256Hex(prev + "|" + canonical(ts, e, risk, pc, pd, conf));
            jdbc.sql("INSERT INTO audit_log (ts, actor, actor_type, tool, args_hash, decision, rule_id, risk, p_costs_money, "
                            + "p_destroys_data, confidence, outcome, approval_id, prev_hash, row_hash) VALUES (:ts, :actor, :type, "
                            + ":tool, :args, :decision, :rule, :risk, :pc, :pd, :conf, :outcome, :aid, :prev, :hash)")
                    .param("ts", Timestamp.from(ts))
                    .param("actor", e.actor() == null ? "unknown" : e.actor())
                    .param("type", e.actorType().name())
                    .param("tool", e.tool())
                    .param("args", e.argsHash())
                    .param("decision", e.decision().name())
                    .param("rule", e.ruleId())
                    .param("risk", risk).param("pc", pc).param("pd", pd).param("conf", conf)
                    .param("outcome", e.outcome())
                    .param("aid", e.approvalId())
                    .param("prev", prev)
                    .param("hash", rowHash)
                    .update();
        });
    }

    static String canonical(Instant ts, AuditEntry e, Double risk, Double pc, Double pd, Double conf) {
        return String.join("|", ts.toString(), String.valueOf(e.actor()), e.actorType().name(), e.tool(), e.argsHash(),
                e.decision().name(), String.valueOf(e.ruleId()), String.valueOf(risk), String.valueOf(pc),
                String.valueOf(pd), String.valueOf(conf), String.valueOf(e.outcome()), String.valueOf(e.approvalId()));
    }
}
