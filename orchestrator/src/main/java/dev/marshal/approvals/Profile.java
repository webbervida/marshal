package dev.marshal.approvals;

import java.util.Locale;

/**
 * The deployment profile under which approvals are judged. Every profile admits real humans;
 * {@link #DEMO} also admits {@link Role#DEMO_HUMAN} and {@link #CI} also admits {@link
 * Role#CI_SCRIPTED_NOT_HUMAN}, and approvals by either are never releasable. Consequently a
 * scripted key can satisfy {@link HighImpactAction#RELEASE_SIGNOFF} only under {@link #CI}, and
 * even then the outcome is not releasable.
 */
public enum Profile {
    NORMAL,
    DEMO,
    CI;

    /** Whether a signature by {@code signer} satisfies a request that requires {@code required}. */
    public boolean admits(Role signer, Role required) {
        return switch (signer) {
            case PLATFORM_APPROVER -> true;
            case HUMAN -> required == Role.HUMAN;
            case DEMO_HUMAN -> this == DEMO;
            case CI_SCRIPTED_NOT_HUMAN -> this == CI;
        };
    }

    /** The lowercase name used on the command line and in events. */
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Profile fromWire(String wire) {
        for (Profile p : values()) {
            if (p.wire().equals(wire)) {
                return p;
            }
        }
        throw new IllegalArgumentException("unknown profile: " + wire + " (expected normal, demo or ci)");
    }
}
