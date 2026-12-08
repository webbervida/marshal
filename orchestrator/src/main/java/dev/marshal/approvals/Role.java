package dev.marshal.approvals;

/**
 * What a principal in the trust set is. The constant's {@link #name()} is its wire form in the
 * roles file and in events. Only {@link #HUMAN} and {@link #PLATFORM_APPROVER} are real people
 * whose approvals can lead to a release.
 */
public enum Role {
    HUMAN("human"),
    /** A human with platform-level authority; satisfies any requirement {@link #HUMAN} does. */
    PLATFORM_APPROVER("human"),
    /** A throwaway key for demonstrations; never releasable. */
    DEMO_HUMAN("demo"),
    /** A key held by a script; explicitly not a person; never releasable. */
    CI_SCRIPTED_NOT_HUMAN("ci");

    private final String actorKind;

    Role(String actorKind) {
        this.actorKind = actorKind;
    }

    /** The event-log actor for a decision by {@code principal}, e.g. {@code human:will@example.com}. */
    String actor(String principal) {
        return actorKind + ":" + principal;
    }

    /** Whether a request may demand this role; demo and CI keys can only ever stand in. */
    boolean requirable() {
        return this == HUMAN || this == PLATFORM_APPROVER;
    }

    /** Whether an approval by this role may count towards a release. */
    boolean releasable() {
        return requirable();
    }
}
