package dev.madhukoppu.gatekeeper.domain.approval;

import java.util.EnumSet;
import java.util.Set;

/** The approval state machine. Only the transitions listed here are legal. */
public enum ApprovalStatus {
    PENDING_APPROVAL,
    APPROVED,
    EXECUTING,
    SUCCEEDED,
    FAILED,
    INTERRUPTED,
    REJECTED,
    EXPIRED,
    DENIED;

    public Set<ApprovalStatus> next() {
        return switch (this) {
            case PENDING_APPROVAL -> EnumSet.of(APPROVED, REJECTED, EXPIRED);
            case APPROVED -> EnumSet.of(EXECUTING, FAILED);
            case EXECUTING -> EnumSet.of(SUCCEEDED, FAILED, INTERRUPTED);
            default -> EnumSet.noneOf(ApprovalStatus.class);
        };
    }

    public boolean canMoveTo(ApprovalStatus target) {
        return next().contains(target);
    }

    public boolean isTerminal() {
        return next().isEmpty();
    }
}
