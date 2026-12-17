package dev.madhukoppu.gatekeeper.support;

import dev.madhukoppu.gatekeeper.adapters.mock.MockWorkload;
import dev.madhukoppu.gatekeeper.application.ApprovalService;
import dev.madhukoppu.gatekeeper.application.ExecutionService;
import dev.madhukoppu.gatekeeper.application.GateService;
import dev.madhukoppu.gatekeeper.application.ReadService;
import dev.madhukoppu.gatekeeper.application.port.ToolSwitches;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Full Spring context in MODE=mock on embedded Postgres, with a controllable risk model. */
@SpringBootTest
@Import(TestBeans.class)
public abstract class IntegrationTest {

    protected static final String FIRST_INSTANCE = "ocid1.instance.oc1.mock.inst0001";
    protected static final String TESTER = "agent:test";

    @Autowired protected JdbcClient jdbc;
    @Autowired protected MockWorkload workload;
    @Autowired protected StubRisk risk;
    @Autowired protected GateService gate;
    @Autowired protected ReadService reads;
    @Autowired protected ApprovalService approvals;
    @Autowired protected ExecutionService execution;
    @Autowired protected ToolSwitches switches;

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry registry) {
        EmbeddedDb.springProperties().forEach((k, v) -> registry.add(k, () -> v));
    }

    @BeforeEach
    void cleanState() {
        jdbc.sql("TRUNCATE executions, approvals, plans, tool_switches").update();
        workload.reset();
        risk.reset();
    }

    protected ApprovalStatus statusOf(UUID id) {
        return approvals.find(id).orElseThrow().status();
    }

    protected long executionRows(UUID id) {
        return jdbc.sql("SELECT count(*) FROM executions WHERE approval_id = :id").param("id", id).query(Long.class).single();
    }
}
