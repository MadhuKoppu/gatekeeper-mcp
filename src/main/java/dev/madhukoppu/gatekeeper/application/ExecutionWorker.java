package dev.madhukoppu.gatekeeper.application;

import dev.madhukoppu.gatekeeper.application.port.ApprovalRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Background loop: reconcile on startup, then keep running approved work and expiring stale approvals. */
@Component
public class ExecutionWorker {

    private static final Logger log = LoggerFactory.getLogger(ExecutionWorker.class);

    private final ExecutionService execution;
    private final ApprovalRepository approvals;
    private final GatekeeperProperties props;
    private final Clock clock;

    public ExecutionWorker(ExecutionService execution, ApprovalRepository approvals, GatekeeperProperties props, Clock clock) {
        this.execution = execution;
        this.approvals = approvals;
        this.props = props;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        int n = execution.reconcile(props.execution().reconcileOnStartup());
        if (n > 0) {
            log.warn("startup reconciliation handled {} interrupted execution(s)", n);
        }
    }

    @Scheduled(fixedDelayString = "${gatekeeper.execution.poll-interval:2s}", initialDelayString = "${gatekeeper.execution.poll-interval:2s}")
    public void tick() {
        try {
            approvals.expirePending(clock.instant());
            execution.reconcile(false);
            execution.drainApproved();
        } catch (RuntimeException e) {
            log.error("worker tick failed", e);
        }
    }
}
