package dev.marshal.engine;

/**
 * Per-run limits (BUD-01). Exceeding any of them is a safe stop, and no new work is issued while spend is over
 * a limit (not even after a resume). Spend already in flight when a limit is crossed is still paid.
 */
public record Budget(long maxTokens, double maxUsd, long maxAgentSeconds, int maxRetries) {
    public static Budget unlimitedForTests() {
        return new Budget(Long.MAX_VALUE, Double.MAX_VALUE, Long.MAX_VALUE, 1000);
    }
}
