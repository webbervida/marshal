package dev.marshal.approvals;

import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import java.util.Map;
import java.util.Optional;

/**
 * Binds a run to the trust set and profile it started with. The run records both in its {@code run.config}; every
 * later process that judges or submits a decision for the run (a resumed orchestrator, {@code marshal approve},
 * {@code marshal stop}) must load the same trust set and use the same profile, or it is refused. Without this, a
 * caller could bring their own allowed_signers and roles files, or choose a laxer profile, and sign as anyone.
 */
public final class RunTrust {
    public static final String TRUST_SET_HASH = "approval_trust_set_hash";
    public static final String PROFILE = "approval_profile";

    private RunTrust() {}

    /** Adds the binding to a run's config map. */
    public static void record(Map<String, Object> config, TrustSet trust, Profile profile) {
        config.put(TRUST_SET_HASH, trust.hash());
        config.put(PROFILE, profile.wire());
    }

    /** The profile the run recorded, if it recorded one. */
    public static Optional<Profile> recordedProfile(EventLog log, String runId) {
        return config(log, runId)
                .map(e -> e.payload().path(PROFILE).asText(""))
                .filter(s -> !s.isEmpty())
                .map(Profile::fromWire);
    }

    /**
     * Throws unless {@code trust} (and {@code profile}, when given) is what the run recorded. A run that never
     * recorded a binding (older runs) is refused too, unless {@code allowUnbound}.
     */
    public static void requireSame(EventLog log, String runId, TrustSet trust, Profile profile, boolean allowUnbound) {
        Optional<Event> config = config(log, runId);
        if (config.isEmpty()) {
            throw new IllegalStateException("run " + runId + " has no run.config");
        }
        String recorded = config.get().payload().path(TRUST_SET_HASH).asText("");
        if (recorded.isEmpty()) {
            if (allowUnbound) {
                return;
            }
            throw new IllegalStateException("run " + runId + " recorded no approval trust set; refusing");
        }
        if (!recorded.equals(trust.hash())) {
            throw new IllegalStateException("run " + runId + " was started with trust set " + recorded
                    + " but the allowed_signers and roles files given hash to " + trust.hash()
                    + "; decisions are judged only against the run's own trust set");
        }
        String recordedProfile = config.get().payload().path(PROFILE).asText("");
        if (profile != null && !recordedProfile.equals(profile.wire())) {
            throw new IllegalStateException(
                    "run " + runId + " uses approval profile '" + recordedProfile + "', not '" + profile.wire() + "'");
        }
    }

    private static Optional<Event> config(EventLog log, String runId) {
        return log.read(runId).stream()
                .filter(e -> e.type().equals("run.config"))
                .findFirst();
    }
}
