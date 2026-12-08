package dev.marshal.approvals;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.store.Event;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The approvals of one run, projected purely from its events. Rules:
 *
 * <ul>
 *   <li>{@code approval.requested} opens a request; a repeated request id means the log is not one
 *       Marshal wrote, and projection fails rather than guess.
 *   <li>The first {@code approval.granted} or {@code approval.rejected} for a pending request
 *       decides it; any later decision for the same request is ignored, so concurrent submitters
 *       always resolve to the same answer.
 *   <li>{@code approval.voided} closes a pending or granted request.
 *   <li>{@code approval.invalid} changes nothing.
 *   <li>A pending request whose expiry is at or before "now" reads as {@link ApprovalStatus#EXPIRED}.
 * </ul>
 */
final class ApprovalLedger {

    static final String REQUESTED = "approval.requested";
    static final String GRANTED = "approval.granted";
    static final String REJECTED = "approval.rejected";
    static final String INVALID = "approval.invalid";
    static final String VOIDED = "approval.voided";

    /** One request and the state recorded for it (never {@link ApprovalStatus#EXPIRED}: that depends on time). */
    record Entry(ApprovalRequest request, ApprovalStatus recorded) {
        ApprovalStatus statusAt(Instant now) {
            return recorded == ApprovalStatus.PENDING && !now.isBefore(request.expiresAt())
                    ? ApprovalStatus.EXPIRED
                    : recorded;
        }
    }

    private final Map<String, Entry> entries;

    private ApprovalLedger(Map<String, Entry> entries) {
        this.entries = Collections.unmodifiableMap(entries);
    }

    static ApprovalLedger project(List<Event> events) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Event e : events) {
            JsonNode p = e.payload();
            switch (e.type()) {
                case REQUESTED -> {
                    ApprovalRequest r = ApprovalRequest.fromPayload(e.runId(), p);
                    if (entries.putIfAbsent(r.requestId(), new Entry(r, ApprovalStatus.PENDING)) != null) {
                        throw new IllegalStateException(
                                "run " + e.runId() + " requests " + r.requestId() + " twice (seq " + e.seq() + ")");
                    }
                }
                case GRANTED -> transition(entries, p, ApprovalStatus.GRANTED, ApprovalStatus.PENDING);
                case REJECTED -> transition(entries, p, ApprovalStatus.REJECTED, ApprovalStatus.PENDING);
                case VOIDED ->
                    transition(entries, p, ApprovalStatus.VOIDED, ApprovalStatus.PENDING, ApprovalStatus.GRANTED);
                default -> {} // other events, including approval.invalid, do not affect approvals
            }
        }
        return new ApprovalLedger(entries);
    }

    Optional<Entry> entry(String requestId) {
        return Optional.ofNullable(entries.get(requestId));
    }

    Collection<Entry> entries() {
        return entries.values();
    }

    private static void transition(
            Map<String, Entry> entries, JsonNode payload, ApprovalStatus to, ApprovalStatus... from) {
        Entry entry = entries.get(payload.path("request_id").asText());
        if (entry != null && List.of(from).contains(entry.recorded())) {
            entries.put(entry.request().requestId(), new Entry(entry.request(), to));
        }
    }
}
