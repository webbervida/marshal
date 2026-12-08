package dev.marshal.approvals;

/**
 * The closed list of actions that need a signed human approval. The constant's {@link #name()} is
 * its wire form in events and signed payloads, so constants may be added but never renamed.
 */
public enum HighImpactAction {
    SPEC_CONTRACT_APPROVAL,
    FROZEN_CONTRACT_CHANGE,
    BREAKING_API_CHANGE,
    DESTRUCTIVE_MIGRATION,
    DEPENDENCY_CHANGE,
    POLICY_OVERRIDE,
    BUDGET_EXTENSION,
    RELEASE_SIGNOFF,
    POLICY_BUNDLE_CHANGE
}
