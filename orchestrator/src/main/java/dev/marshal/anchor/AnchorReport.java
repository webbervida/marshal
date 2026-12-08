package dev.marshal.anchor;

import dev.marshal.store.VerifyReport;
import java.util.List;
import java.util.OptionalLong;

/**
 * The result of {@link AnchorVerifier#verify}: the chain's own verification plus a finding for
 * every anchor found for the run.
 *
 * @param headSeq the seq of the run's last event (0 for an empty run)
 */
public record AnchorReport(String runId, VerifyReport chain, long headSeq, List<Finding> findings) {

    public AnchorReport {
        findings = List.copyOf(findings);
    }

    /** Overall outcome, most severe first. Anything but {@link #OK} is an integrity failure. */
    public enum Verdict {
        /** The chain itself does not verify. */
        CHAIN_BROKEN,
        /** An anchor disagrees with the current log: it was rewritten after anchoring. Stop safely. */
        ANCHOR_MISMATCH,
        /** An anchor's signature does not verify against the trust root given. */
        ANCHOR_INVALID,
        /**
         * Nothing contradicts the log, but no anchor was authenticated either: no witness outside the database
         * vouches for it, so this is not counted as protection.
         */
        NOT_ANCHORED,
        OK
    }

    /** How one anchor fared. */
    public enum Status {
        /** Authentic and equal to the current log. */
        CONFIRMED,
        /** Equal to the current log, but no trust root was given to authenticate it: not counted as protection. */
        UNVERIFIED,
        /** The anchored head hash differs from the current log's event at that seq, or that event is gone. */
        MISMATCH,
        /** Its signature does not verify. */
        INVALID
    }

    public record Finding(Anchor anchor, Status status, String detail) {}

    public Verdict verdict() {
        if (!chain.ok()) {
            return Verdict.CHAIN_BROKEN;
        }
        if (findings.stream().anyMatch(f -> f.status() == Status.MISMATCH)) {
            return Verdict.ANCHOR_MISMATCH;
        }
        if (findings.stream().anyMatch(f -> f.status() == Status.INVALID)) {
            return Verdict.ANCHOR_INVALID;
        }
        if (findings.stream().noneMatch(f -> f.status() == Status.CONFIRMED)) {
            return Verdict.NOT_ANCHORED;
        }
        return Verdict.OK;
    }

    public boolean ok() {
        return verdict() == Verdict.OK;
    }

    /** The lowest anchored seq at which the log disagrees with an anchor. */
    public OptionalLong firstMismatchSeq() {
        return findings.stream()
                .filter(f -> f.status() == Status.MISMATCH)
                .mapToLong(f -> f.anchor().statement().seq())
                .min();
    }

    /** The highest seq protected by a confirmed anchor. */
    public OptionalLong lastConfirmedSeq() {
        return findings.stream()
                .filter(f -> f.status() == Status.CONFIRMED)
                .mapToLong(f -> f.anchor().statement().seq())
                .max();
    }

    /** Events after the last confirmed anchor: what a full rewrite could still change undetected. */
    public long unprotectedTail() {
        return headSeq - lastConfirmedSeq().orElse(0);
    }
}
