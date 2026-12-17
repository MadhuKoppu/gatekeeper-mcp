package dev.madhukoppu.gatekeeper.adapters.persistence;

import dev.madhukoppu.gatekeeper.application.GateService;
import dev.madhukoppu.gatekeeper.application.port.ApprovalRepository;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.approval.Approval;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.approval.WriteRequest;
import dev.madhukoppu.gatekeeper.domain.risk.RiskAssessment;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class JdbcApprovalRepository implements ApprovalRepository {

    private static final String COLS = "id, tool, plan_hash, instance_id, requested_by, status, risk, p_costs_money, "
            + "p_destroys_data, confidence, model_failure, reason, decided_by, created_at, decided_at, expires_at, outcome";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public JdbcApprovalRepository(JdbcClient jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    public void insert(Approval a) {
        RiskAssessment r = a.risk();
        jdbc.sql("INSERT INTO approvals (" + COLS + ") VALUES (:id, :tool, :planHash, :instanceId, :requestedBy, :status, "
                        + ":risk, :pc, :pd, :conf, :failure, :reason, :decidedBy, :createdAt, :decidedAt, :expiresAt, :outcome)")
                .param("id", a.id())
                .param("tool", a.request().tool().mcpName())
                .param("planHash", a.request().planHash())
                .param("instanceId", a.request().instanceId())
                .param("requestedBy", a.request().actor())
                .param("status", a.status().name())
                .param("risk", num(r == null ? Double.NaN : r.risk()))
                .param("pc", num(r == null ? Double.NaN : r.pCostsMoney()))
                .param("pd", num(r == null ? Double.NaN : r.pDestroysData()))
                .param("conf", r == null ? null : r.confidence())
                .param("failure", r == null ? null : r.failure())
                .param("reason", a.reason())
                .param("decidedBy", a.decidedBy())
                .param("createdAt", ts(a.createdAt()))
                .param("decidedAt", ts(a.decidedAt()))
                .param("expiresAt", ts(a.expiresAt()))
                .param("outcome", a.outcome())
                .update();
    }

    @Override
    public Optional<Approval> find(UUID id) {
        return jdbc.sql("SELECT " + COLS + " FROM approvals WHERE id = :id").param("id", id).query(this::map).optional();
    }

    @Override
    public boolean decide(UUID id, ApprovalStatus to, String decidedBy, Instant at) {
        if (!ApprovalStatus.PENDING_APPROVAL.canMoveTo(to)) {
            throw new IllegalArgumentException("illegal decision " + to);
        }
        return jdbc.sql("UPDATE approvals SET status = :to, decided_by = :by, decided_at = :at "
                        + "WHERE id = :id AND status = 'PENDING_APPROVAL' AND expires_at > :at")
                .param("to", to.name()).param("by", decidedBy).param("at", ts(at)).param("id", id)
                .update() == 1;
    }

    @Override
    public boolean claim(Approval a, Instant now, Instant leaseUntil) {
        Boolean won = tx.execute(status -> {
            int n = jdbc.sql("UPDATE approvals SET status = 'EXECUTING' WHERE id = :id AND status = 'APPROVED'")
                    .param("id", a.id()).update();
            if (n != 1) {
                return false;
            }
            try {
                insertExecution(a, now, leaseUntil);
                return true;
            } catch (DuplicateKeyException e) {
                status.setRollbackOnly();
                return false;
            }
        });
        return Boolean.TRUE.equals(won);
    }

    @Override
    public Optional<Approval> claimNext(Instant now, Instant autoDecidedBefore, Function<Tool, Duration> lease) {
        return tx.execute(status -> {
            Optional<UUID> id = jdbc.sql("""
                            UPDATE approvals SET status = 'EXECUTING'
                            WHERE id = (SELECT id FROM approvals
                                        WHERE status = 'APPROVED'
                                          AND (decided_by IS DISTINCT FROM :auto OR decided_at < :autoBefore)
                                        ORDER BY decided_at, id
                                        LIMIT 1
                                        FOR UPDATE SKIP LOCKED)
                            RETURNING id""")
                    .param("auto", GateService.AUTO_APPROVER)
                    .param("autoBefore", ts(autoDecidedBefore))
                    .query(UUID.class).optional();
            if (id.isEmpty()) {
                return Optional.<Approval>empty();
            }
            Approval a = find(id.get()).orElseThrow();
            try {
                insertExecution(a, now, now.plus(lease.apply(a.request().tool())));
            } catch (DuplicateKeyException e) {
                status.setRollbackOnly();
                return Optional.<Approval>empty();
            }
            return Optional.of(a);
        });
    }

    private void insertExecution(Approval a, Instant now, Instant leaseUntil) {
        jdbc.sql("INSERT INTO executions (approval_id, idempotency_key, status, started_at, lease_until) "
                        + "VALUES (:id, :key, 'EXECUTING', :now, :lease)")
                .param("id", a.id())
                .param("key", a.request().idempotencyKey(a.id()))
                .param("now", ts(now))
                .param("lease", ts(leaseUntil))
                .update();
    }

    @Override
    public boolean finish(UUID id, ApprovalStatus from, ApprovalStatus to, String outcome, Instant at) {
        if (!from.canMoveTo(to)) {
            throw new IllegalArgumentException("illegal transition " + from + " -> " + to);
        }
        Boolean done = tx.execute(s -> {
            int n = jdbc.sql("UPDATE approvals SET status = :to, outcome = :outcome WHERE id = :id AND status = :from")
                    .param("to", to.name()).param("outcome", outcome).param("id", id).param("from", from.name())
                    .update();
            if (n == 1) {
                jdbc.sql("UPDATE executions SET status = :to, finished_at = :at, output_excerpt = :out WHERE approval_id = :id")
                        .param("to", to.name()).param("at", ts(at)).param("out", excerpt(outcome)).param("id", id)
                        .update();
            }
            return n == 1;
        });
        return Boolean.TRUE.equals(done);
    }

    @Override
    public List<Approval> findStaleExecuting(Instant now) {
        return jdbc.sql("SELECT " + prefixed() + " FROM approvals a JOIN executions e ON e.approval_id = a.id "
                        + "WHERE a.status = 'EXECUTING' AND e.lease_until < :now")
                .param("now", ts(now)).query(this::map).list();
    }

    @Override
    public int expirePending(Instant now) {
        return jdbc.sql("UPDATE approvals SET status = 'EXPIRED', outcome = 'expired before a decision' "
                        + "WHERE status = 'PENDING_APPROVAL' AND expires_at <= :now")
                .param("now", ts(now)).update();
    }

    @Override
    public List<Approval> findByStatus(ApprovalStatus status, int limit) {
        return jdbc.sql("SELECT " + COLS + " FROM approvals WHERE status = :s ORDER BY created_at LIMIT :limit")
                .param("s", status.name()).param("limit", limit).query(this::map).list();
    }

    @Override
    public List<Approval> findRecent(int limit) {
        return jdbc.sql("SELECT " + COLS + " FROM approvals ORDER BY created_at DESC LIMIT :limit")
                .param("limit", limit).query(this::map).list();
    }

    private Approval map(ResultSet rs, int row) throws SQLException {
        Tool tool = Tool.fromMcpName(rs.getString("tool"));
        WriteRequest req = new WriteRequest(tool, trim(rs.getString("plan_hash")), rs.getString("instance_id"),
                rs.getString("requested_by"));
        String failure = rs.getString("model_failure");
        Double risk = (Double) rs.getObject("risk");
        RiskAssessment r;
        if (failure != null) {
            r = RiskAssessment.failed(failure);
        } else if (risk == null) {
            r = null;
        } else {
            r = new RiskAssessment(rs.getDouble("p_costs_money"), rs.getDouble("p_destroys_data"), risk,
                    rs.getDouble("confidence"), null);
        }
        return new Approval(rs.getObject("id", UUID.class), req, ApprovalStatus.valueOf(rs.getString("status")), r,
                rs.getString("reason"), rs.getString("decided_by"), instant(rs, "created_at"), instant(rs, "decided_at"),
                instant(rs, "expires_at"), rs.getString("outcome"));
    }

    private static String prefixed() {
        return String.join(", ", java.util.Arrays.stream(COLS.split(", ")).map(c -> "a." + c).toList());
    }

    private static Instant instant(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static Double num(double d) {
        return Double.isNaN(d) ? null : d;
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static String excerpt(String s) {
        return s == null || s.length() <= 4000 ? s : s.substring(s.length() - 4000);
    }
}
