package dev.marshal.engine;

/** Resources one attempt consumed. */
public record Usage(long tokens, double usd, long agentSeconds) {
    public static final Usage NONE = new Usage(0, 0, 0);

    public Usage plus(Usage o) {
        return o == null ? this : new Usage(tokens + o.tokens, usd + o.usd, agentSeconds + o.agentSeconds);
    }
}
