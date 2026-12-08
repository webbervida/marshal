package dev.marshal.engine;

/** Run lifecycle. {@code STOPPED_SAFE} is resumable and distinct from {@code FAILED}. */
public enum RunStatus {
    RUNNING,
    AWAITING_HUMAN,
    STOPPING,
    STOPPED_SAFE,
    NEEDS_HUMAN,
    SUCCEEDED,
    FAILED
}
