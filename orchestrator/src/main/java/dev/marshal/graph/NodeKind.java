package dev.marshal.graph;

/**
 * What executes a node. Agents produce artifacts and proposals only; gates are deterministic
 * checks; human nodes wait for a signed decision; joins synchronize parallel branches.
 */
public enum NodeKind {
    AGENT,
    GATE,
    HUMAN,
    JOIN,
    SYSTEM
}
