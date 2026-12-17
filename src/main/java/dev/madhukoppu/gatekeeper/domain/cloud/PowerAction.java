package dev.madhukoppu.gatekeeper.domain.cloud;

public enum PowerAction {
    STOP("SOFTSTOP", "STOPPED"),
    START("START", "RUNNING");

    private final String ociAction;
    private final String targetState;

    PowerAction(String ociAction, String targetState) {
        this.ociAction = ociAction;
        this.targetState = targetState;
    }

    public String ociAction() {
        return ociAction;
    }

    /** The lifecycle state that proves the action took effect (used by restart reconciliation). */
    public String targetState() {
        return targetState;
    }
}
