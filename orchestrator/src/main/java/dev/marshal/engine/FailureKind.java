package dev.marshal.engine;

/**
 * Error taxonomy (§8). Unknown errors are treated as permanent: retrying something we do not
 * understand is how runs loop forever.
 */
public enum FailureKind {
    /** Provider 5xx/overload, sandbox hiccup: retry with capped, jittered backoff. */
    TRANSIENT,
    /** Wrong output (tests red, schema invalid): rework with feedback, then the fallback chain. */
    PERMANENT,
    /** Same failing test and equivalent diff twice: skip straight to the next fallback level. */
    STALLED,
    /** A policy denial that blocks progress: escalate to a human. */
    POLICY,
    /** Token, money or wall-clock budget exhausted: safe stop. */
    BUDGET,
    UNKNOWN,
    /**
     * The agent reported itself blocked again on the attempt after a block: another attempt would repeat it,
     * so a person decides at once.
     */
    BLOCKED
}
