package dev.marshal.engine;

/**
 * The fallback chain for agent nodes, Anthropic models only. The level is derived from the attempt
 * history, so it is recorded implicitly in the log and replays identically.
 */
public enum Fallback {
    /** First try: configured model and effort. */
    STANDARD,
    /** Retry with the structured gate feedback from the previous attempt. */
    WITH_FEEDBACK,
    /** Fresh context at higher reasoning effort (Opus roles) or the next tier up (Sonnet/Haiku roles). */
    ESCALATED_MODEL,
    /** Ask the planner to split the task smaller; the split is a re-plan the orchestrator validates. */
    SPLIT_TASK,
    /** Out of automatic options: a human decides. */
    HUMAN;

    public Fallback next() {
        return switch (this) {
            case STANDARD -> WITH_FEEDBACK;
            case WITH_FEEDBACK -> ESCALATED_MODEL;
            case ESCALATED_MODEL -> SPLIT_TASK;
            case SPLIT_TASK, HUMAN -> HUMAN;
        };
    }
}
