package dev.marshal.graph;

/**
 * How a node with several upstream branches decides it may start.
 *
 * <p>{@code ALL_SUCCEED}: every dependency succeeded; any failure fails the join and cancels running
 * siblings. That is the only policy the testing fan-out uses. {@code ANY_SUCCEED} exists for
 * best-of-N candidate branches.
 */
public enum JoinPolicy {
    ALL_SUCCEED,
    ANY_SUCCEED
}
