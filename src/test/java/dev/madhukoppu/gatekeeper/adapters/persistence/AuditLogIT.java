package dev.madhukoppu.gatekeeper.adapters.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.madhukoppu.gatekeeper.domain.Hashing;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.ActorType;
import dev.madhukoppu.gatekeeper.domain.audit.AuditEntry.Decision;
import dev.madhukoppu.gatekeeper.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

class AuditLogIT extends IntegrationTest {

    @Test
    void auditRowsCannotBeUpdatedOrDeleted() {
        reads.listInstances(TESTER);

        assertThatThrownBy(() -> jdbc.sql("UPDATE audit_log SET decision = 'APPROVED'").update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM audit_log").update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("TRUNCATE audit_log").update())
                .isInstanceOf(DataAccessException.class).hasMessageContaining("append-only");
    }

    @Test
    void theHashChainVerifiesEndToEnd() {
        reads.listInstances(TESTER);
        reads.freeTierUsage(TESTER);

        List<Map<String, Object>> rows = jdbc.sql("SELECT * FROM audit_log ORDER BY id").query().listOfRows();
        String prev = JdbcAuditLog.GENESIS;
        for (Map<String, Object> r : rows) {
            assertThat(((String) r.get("prev_hash")).trim()).isEqualTo(prev);
            AuditEntry e = new AuditEntry((String) r.get("actor"), ActorType.valueOf((String) r.get("actor_type")),
                    (String) r.get("tool"), ((String) r.get("args_hash")).trim(), Decision.valueOf((String) r.get("decision")),
                    (String) r.get("rule_id"), null, (String) r.get("outcome"), (UUID) r.get("approval_id"));
            String canonical = JdbcAuditLog.canonical(((java.sql.Timestamp) r.get("ts")).toInstant(), e,
                    (Double) r.get("risk"), (Double) r.get("p_costs_money"), (Double) r.get("p_destroys_data"),
                    (Double) r.get("confidence"));
            String expected = Hashing.sha256Hex(prev + "|" + canonical);
            assertThat(((String) r.get("row_hash")).trim()).as("row %s", r.get("id")).isEqualTo(expected);
            prev = expected;
        }
        assertThat(rows).isNotEmpty();
    }
}
