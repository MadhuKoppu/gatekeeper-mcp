package dev.madhukoppu.gatekeeper.it;

import static org.assertj.core.api.Assertions.assertThat;

import dev.madhukoppu.gatekeeper.GatekeeperApplication;
import dev.madhukoppu.gatekeeper.adapters.mock.MockWorkload;
import dev.madhukoppu.gatekeeper.application.ApprovalService;
import dev.madhukoppu.gatekeeper.application.ExecutionService;
import dev.madhukoppu.gatekeeper.application.GateOutcome;
import dev.madhukoppu.gatekeeper.application.GateOutcome.Status;
import dev.madhukoppu.gatekeeper.application.GateService;
import dev.madhukoppu.gatekeeper.application.port.ApprovalRepository;
import dev.madhukoppu.gatekeeper.domain.Tool;
import dev.madhukoppu.gatekeeper.domain.approval.Approval;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.approval.WriteRequest;
import dev.madhukoppu.gatekeeper.support.EmbeddedDb;
import dev.madhukoppu.gatekeeper.support.StubRisk;
import dev.madhukoppu.gatekeeper.support.TestBeans;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The headline guarantee: an approved action survives a restart and runs exactly once, however many workers,
 * clicks and retries race for it. Each "process" here is a separate Spring context on the same Postgres.
 */
class RestartExactlyOnceIT {

    static final String VM = "ocid1.instance.oc1.mock.inst0001";

    /**
     * Command-line args, not builder.properties(): those are *default* properties with the lowest precedence,
     * so application.yml would silently win and point at localhost:5432.
     */
    static ConfigurableApplicationContext boot() {
        Map<String, Object> props = new HashMap<>(EmbeddedDb.springProperties());
        props.put("server.port", "0");
        String[] args = props.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        return new SpringApplicationBuilder(GatekeeperApplication.class, TestBeans.class).run(args);
    }

    @BeforeEach
    void clean() {
        try (var ctx = boot()) {
            ctx.getBean(JdbcClient.class).sql("TRUNCATE executions, approvals, plans, tool_switches").update();
        }
    }

    @Test
    void restartWhilePendingThenApproveRunsExactlyOnce() throws Exception {
        UUID id;
        // Process 1: the agent asks, the gate parks it. Then the process dies.
        try (var p1 = boot()) {
            p1.getBean(StubRisk.class).answer(StubRisk.highRisk());
            GateOutcome out = p1.getBean(GateService.class).submit(WriteRequest.power(Tool.STOP_INSTANCE, VM, "agent:test"));
            assertThat(out.status()).isEqualTo(Status.PENDING_APPROVAL);
            id = out.approvalId();
        }

        // Process 2: a fresh JVM state. The approval is still there.
        try (var p2 = boot()) {
            ApprovalService approvals = p2.getBean(ApprovalService.class);
            ExecutionService execution = p2.getBean(ExecutionService.class);
            MockWorkload workload = p2.getBean(MockWorkload.class);
            assertThat(approvals.find(id).orElseThrow().status()).isEqualTo(ApprovalStatus.PENDING_APPROVAL);

            // A double-click: two approvals race. Exactly one wins.
            List<Boolean> wins = race(2, () -> approvals.approve(id, "human:test"));
            assertThat(wins).containsExactlyInAnyOrder(true, false);

            // Eight workers and a synchronous retry all race to execute it.
            List<Callable<Object>> racers = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                racers.add(execution::drainApproved);
            }
            racers.add(() -> execution.executeNow(id));
            raceAll(racers);

            assertThat(workload.executionCount()).as("real side effects").isEqualTo(1);
            assertThat(approvals.find(id).orElseThrow().status()).isEqualTo(ApprovalStatus.SUCCEEDED);
            assertThat(p2.getBean(JdbcClient.class).sql("SELECT count(*) FROM executions WHERE approval_id = :id")
                    .param("id", id).query(Long.class).single()).isEqualTo(1);

            // And later attempts are no-ops too.
            assertThat(execution.drainApproved()).isZero();
            assertThat(execution.executeNow(id).status()).isEqualTo(Status.IN_PROGRESS);
            assertThat(workload.executionCount()).isEqualTo(1);
        }
    }

    @Test
    void crashMidExecutionIsReconciledNeverBlindlyRerun() {
        UUID id;
        try (var p1 = boot()) {
            p1.getBean(StubRisk.class).answer(StubRisk.highRisk());
            id = p1.getBean(GateService.class).submit(WriteRequest.power(Tool.STOP_INSTANCE, VM, "agent:test")).approvalId();
            p1.getBean(ApprovalService.class).approve(id, "human:test");
            // The worker claims it ... and the process dies before the OCI call.
            ApprovalRepository repo = p1.getBean(ApprovalRepository.class);
            Approval a = repo.find(id).orElseThrow();
            assertThat(repo.claim(a, Instant.now(), Instant.now().plusSeconds(120))).isTrue();
        }

        // On startup the reconciler sees EXECUTING, checks the real instance (still RUNNING), and stops there.
        try (var p2 = boot()) {
            Approval after = p2.getBean(ApprovalService.class).find(id).orElseThrow();
            assertThat(after.status()).isEqualTo(ApprovalStatus.INTERRUPTED);
            assertThat(p2.getBean(MockWorkload.class).executionCount()).isZero();
            assertThat(p2.getBean(ExecutionService.class).drainApproved()).isZero();
        }
    }

    @Test
    void crashAfterTheEffectHappenedIsReconciledAsSucceeded() {
        UUID id;
        try (var p1 = boot()) {
            p1.getBean(StubRisk.class).answer(StubRisk.highRisk());
            // start_instance on a RUNNING instance: its target state is already true in the real world.
            id = p1.getBean(GateService.class).submit(WriteRequest.power(Tool.START_INSTANCE, VM, "agent:test")).approvalId();
            p1.getBean(ApprovalService.class).approve(id, "human:test");
            ApprovalRepository repo = p1.getBean(ApprovalRepository.class);
            repo.claim(repo.find(id).orElseThrow(), Instant.now(), Instant.now().plusSeconds(120));
        }
        try (var p2 = boot()) {
            assertThat(p2.getBean(ApprovalService.class).find(id).orElseThrow().status()).isEqualTo(ApprovalStatus.SUCCEEDED);
            assertThat(p2.getBean(MockWorkload.class).executionCount()).isZero();
        }
    }

    private static <T> List<T> race(int n, Callable<T> task) throws Exception {
        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            tasks.add(task::call);
        }
        @SuppressWarnings("unchecked")
        List<T> results = (List<T>) raceAll(tasks);
        return results;
    }

    /** Starts every task at the same instant. */
    private static List<Object> raceAll(List<Callable<Object>> tasks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(tasks.size())) {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> t : tasks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return t.call();
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> f : futures) {
                results.add(f.get());
            }
            return results;
        }
    }
}
