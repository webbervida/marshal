package dev.marshal.anchor;

import dev.marshal.anchor.AnchorReport.Finding;
import dev.marshal.anchor.AnchorReport.Status;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.VerifyReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Checks a run's log against its external anchors. The chain is recomputed first ({@link
 * EventLog#verify}); then every anchor's head hash is compared with the hash of the event at the
 * anchored seq in the <em>current</em> log. A full rewrite with recomputed hashes passes the chain
 * check but changes those hashes, so it surfaces here as {@link Status#MISMATCH}.
 *
 * <p>A mismatch is reported whether or not the anchor's signature could be checked: either the log
 * or the anchor store was altered, and both mean stop.
 */
public final class AnchorVerifier {
    private final EventLog log;
    private final List<AnchorSource> sources;

    public AnchorVerifier(EventLog log, List<AnchorSource> sources) {
        this.log = Objects.requireNonNull(log, "log");
        this.sources = List.copyOf(sources);
    }

    public AnchorReport verify(String runId) {
        VerifyReport chain = log.verify(runId);
        Map<Long, String> hashes = log.read(runId).stream().collect(Collectors.toMap(Event::seq, Event::hash));
        long headSeq = log.head(runId).map(Event::seq).orElse(0L);
        List<Finding> findings = new ArrayList<>();
        for (AnchorSource source : sources) {
            for (AnchorSource.Checked c : source.anchors(runId)) {
                findings.add(judge(c, hashes::get));
            }
        }
        return new AnchorReport(runId, chain, headSeq, findings);
    }

    private static Finding judge(AnchorSource.Checked c, Function<Long, String> hashAt) {
        AnchorStatement s = c.anchor().statement();
        String current = hashAt.apply(s.seq());
        if (!s.headHash().equals(current)) {
            return new Finding(
                    c.anchor(),
                    Status.MISMATCH,
                    current == null
                            ? "anchored seq " + s.seq() + " no longer exists in the log"
                            : "anchored " + s.headHash() + " but the log now has " + current);
        }
        return switch (c.authenticity()) {
            case AUTHENTIC -> new Finding(c.anchor(), Status.CONFIRMED, c.detail());
            case FORGED -> new Finding(c.anchor(), Status.INVALID, c.detail());
            case UNCHECKED -> new Finding(c.anchor(), Status.UNVERIFIED, c.detail());
        };
    }
}
