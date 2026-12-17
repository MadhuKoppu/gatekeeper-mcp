package dev.madhukoppu.gatekeeper.application.port;

import dev.madhukoppu.gatekeeper.domain.approval.Approval;
import dev.madhukoppu.gatekeeper.domain.approval.ApprovalStatus;
import dev.madhukoppu.gatekeeper.domain.Tool;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Durable approval state. Every status change is a compare-and-set: it only succeeds if the row is still
 * in the expected status, so concurrent callers cannot both win.
 */
public interface ApprovalRepository {

    void insert(Approval approval);

    Optional<Approval> find(UUID id);

    /** PENDING_APPROVAL -> APPROVED/REJECTED. Returns false if someone else got there first. */
    boolean decide(UUID id, ApprovalStatus to, String decidedBy, Instant at);

    /**
     * APPROVED -> EXECUTING for one specific approval, plus an executions row with a UNIQUE idempotency key,
     * in one transaction. Returns false if the row was not APPROVED or the key already exists.
     */
    boolean claim(Approval approval, Instant now, Instant leaseUntil);

    /**
     * Claims the oldest APPROVED row ({@code FOR UPDATE SKIP LOCKED}, so parallel workers never pick the same row).
     * Auto-approved rows are left to the synchronous path until {@code autoDecidedBefore}.
     */
    Optional<Approval> claimNext(Instant now, Instant autoDecidedBefore, Function<Tool, Duration> lease);

    /** EXECUTING/APPROVED -> terminal status with outcome text. */
    boolean finish(UUID id, ApprovalStatus from, ApprovalStatus to, String outcome, Instant at);

    /** EXECUTING rows whose lease expired: their process died mid-flight. */
    List<Approval> findStaleExecuting(Instant now);

    int expirePending(Instant now);

    List<Approval> findByStatus(ApprovalStatus status, int limit);

    List<Approval> findRecent(int limit);
}
