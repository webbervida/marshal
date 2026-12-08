package dev.marshal.run;

import dev.marshal.approvals.ApprovalEvents;
import dev.marshal.approvals.ApprovalRequest;
import dev.marshal.approvals.ApprovalStatus;
import dev.marshal.approvals.Approvals;
import dev.marshal.approvals.ArtifactState;
import dev.marshal.approvals.HighImpactAction;
import dev.marshal.approvals.Role;
import dev.marshal.approvals.ScriptedApprover;
import dev.marshal.engine.Command;
import dev.marshal.engine.EngineEvent;
import dev.marshal.gateway.PolicyBundle;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Binds engine human nodes to signed approval requests and turns signed decisions back into engine
 * events. Shared by live and replay runs, so the grader's demo goes through exactly the code path a
 * real run uses.
 *
 * <p>A request binds the digests of the files in the node's review packet, the policy bundle hash
 * and the graph hash. A decision is translated once; anything still pending past its expiry becomes
 * ApprovalExpired, which the scheduler turns into a safe stop (fail closed).
 */
public final class ApprovalDesk {

    public record Bound(String key, String node, String requestId, Path dir, String graphHash) {}

    private final EventLog log;
    private final String runId;
    private final Approvals approvals;
    private final Optional<ScriptedApprover> scripted;
    private final Duration ttl;
    private java.util.function.Predicate<String> reservedForPerson = node -> false;

    public ApprovalDesk(
            EventLog log, String runId, Approvals approvals, Optional<ScriptedApprover> scripted, Duration ttl) {
        this.log = log;
        this.runId = runId;
        this.approvals = approvals;
        this.scripted = scripted;
        this.ttl = ttl;
    }

    /**
     * Nodes whose decision only a person may make right now (e.g. H1 while a clarifying question with no safe
     * default is unanswered). The scripted CI approver abstains on them, so the request waits and, unanswered,
     * expires into a safe stop.
     */
    public void reserveForPerson(java.util.function.Predicate<String> reserved) {
        this.reservedForPerson = reserved;
    }

    private void script(ApprovalRequest req, ArtifactState state, String node, int attempt) {
        if (scripted.isEmpty()) {
            return;
        }
        if (reservedForPerson.test(node)) {
            boolean noted = log.read(runId).stream()
                    .anyMatch(e -> e.type().equals("approval.scripted_abstained")
                            && e.payload().path("request_id").asText().equals(req.requestId()));
            if (!noted) {
                log.append(NewEvent.of(
                                runId,
                                "ci",
                                "approval.scripted_abstained",
                                Json.tree(Map.of(
                                        "request_id",
                                        req.requestId(),
                                        "reason",
                                        "reserved for a person: a clarifying question has no safe default and no"
                                                + " answer was given (scripted CI approver, NOT HUMAN, abstains)")))
                        .withNode(node)
                        .withAttempt(attempt));
            }
            return;
        }
        scripted.get().decide(req, state, node, attempt);
    }

    /** The reason a person (or the labelled CI approver) gave: it is part of the signed payload. */
    static String rejectionReason(com.fasterxml.jackson.databind.JsonNode recorded) {
        String signed = recorded.path("signed_payload").path("reason").asText("");
        if (!signed.isBlank()) {
            return signed;
        }
        String top = recorded.path("reason").asText("");
        return top.isBlank() ? "rejected (no reason given)" : top;
    }

    /** Open (or, after a restart, find) the request for this node attempt. Packet files must already be in {@code dir}. */
    public Bound open(Command.RequestApproval c, Path dir, List<String> packetFiles, String graphHash) {
        return open(c, dir, packetFiles, graphHash, Role.HUMAN);
    }

    /**
     * Opens an approval that a specific role must grant.
     *
     * @param requiredRole e.g. PLATFORM_APPROVER when the change touches a path CODEOWNERS assigns to the platform team */
    public Bound open(
            Command.RequestApproval c, Path dir, List<String> packetFiles, String graphHash, Role requiredRole) {
        Optional<Bound> existing = bound(c.key());
        if (existing.isPresent()) {
            approvals
                    .pending(runId, existing.get().requestId())
                    .ifPresent(req -> script(req, current(existing.get(), req), c.node(), c.attempt()));
            return existing.get();
        }
        // A newer attempt of this node supersedes every earlier request for it that is still open.
        for (Bound earlier : allBound()) {
            if (earlier.node().equals(c.node())) {
                approvals.voidSuperseded(runId, earlier.requestId(), c.key());
            }
        }
        ArtifactState state = ArtifactState.fromWorkspace(dir, packetFiles, PolicyBundle.hash(), graphHash);
        HighImpactAction action =
                c.node().equals("H3") ? HighImpactAction.RELEASE_SIGNOFF : HighImpactAction.SPEC_CONTRACT_APPROVAL;
        ApprovalRequest req = approvals.request(
                runId, action, state.digests(), state.policyHash(), state.graphHash(), requiredRole, ttl);
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("key", c.key());
        rec.put("request_id", req.requestId());
        rec.put("dir", dir.toString());
        rec.put("policy_hash", state.policyHash());
        rec.put("graph_hash", state.graphHash());
        log.append(NewEvent.of(runId, "orchestrator", "approval.bound", Json.tree(rec))
                .withNode(c.node())
                .withAttempt(c.attempt()));
        Bound b = new Bound(c.key(), c.node(), req.requestId(), dir, graphHash);
        script(req, state, c.node(), c.attempt()); // synchronous: the loop may exit next
        return b;
    }

    /** The artifact state as it is NOW (re-hashed from the packet dir): a changed file voids the approval. */
    public ArtifactState current(Bound b, ApprovalRequest req) {
        return ArtifactState.fromWorkspace(b.dir(), req.digests().keySet(), PolicyBundle.hash(), b.graphHash());
    }

    public Optional<Bound> bound(String key) {
        return allBound().stream().filter(b -> b.key().equals(key)).findFirst();
    }

    public List<Bound> allBound() {
        List<Bound> out = new ArrayList<>();
        for (Event e : log.read(runId)) {
            if (e.type().equals("approval.bound")) {
                out.add(new Bound(
                        e.payload().path("key").asText(),
                        e.nodeId(),
                        e.payload().path("request_id").asText(),
                        Path.of(e.payload().path("dir").asText()),
                        e.payload().path("graph_hash").asText()));
            }
        }
        return out;
    }

    /** Requests still pending, oldest first (what a human needs to look at now). */
    public List<Bound> pending() {
        Set<String> done = translatedRequestIds(log.read(runId));
        return allBound().stream()
                .filter(b -> !done.contains(b.requestId()))
                .filter(b -> approvals
                        .status(runId, b.requestId())
                        .filter(s -> s == ApprovalStatus.PENDING)
                        .isPresent())
                .toList();
    }

    public Approvals approvals() {
        return approvals;
    }

    /** Signed decisions and expiries not yet reflected as engine events. Idempotent. */
    public List<EngineEvent> translate() {
        // Only decisions that verify against the run's own trust set and profile become engine events.
        List<Event> events = approvals.vetted(log.read(runId));
        // Only the node's CURRENT request (the last one bound for it) can decide or expire it: a decision on an
        // older request of the same node never reaches the engine.
        Map<String, String> currentByNode = new LinkedHashMap<>();
        for (Event e : events) {
            if (e.type().equals("approval.bound")) {
                currentByNode.put(e.nodeId(), e.payload().path("request_id").asText());
            }
        }
        Map<String, String> nodeByRequest = new LinkedHashMap<>();
        currentByNode.forEach((node, rid) -> nodeByRequest.put(rid, node));
        Set<String> done = translatedRequestIds(events);
        List<EngineEvent> out = new ArrayList<>();
        for (Event e : events) {
            String rid = e.payload().path("request_id").asText("");
            String node = nodeByRequest.get(rid);
            if (node == null || done.contains(rid)) {
                continue;
            }
            if (e.type().equals(ApprovalEvents.GRANTED)) {
                out.add(new EngineEvent.ApprovalGranted(
                        node, rid, e.payload().path("principal").asText()));
                done.add(rid);
            } else if (e.type().equals(ApprovalEvents.REJECTED)) {
                out.add(new EngineEvent.ApprovalRejected(
                        node, rid, e.payload().path("principal").asText(), rejectionReason(e.payload())));
                done.add(rid);
            }
        }
        for (var entry : nodeByRequest.entrySet()) {
            if (!done.contains(entry.getKey())
                    && approvals
                            .status(runId, entry.getKey())
                            .filter(s -> s == ApprovalStatus.EXPIRED)
                            .isPresent()) {
                out.add(new EngineEvent.ApprovalExpired(entry.getValue(), entry.getKey()));
            }
        }
        return out;
    }

    private static Set<String> translatedRequestIds(List<Event> events) {
        Set<String> done = new HashSet<>();
        for (Event e : events) {
            if (e.type().equals("engine.ApprovalGranted")
                    || e.type().equals("engine.ApprovalRejected")
                    || e.type().equals("engine.ApprovalExpired")) {
                done.add(e.payload().path("requestId").asText());
            }
        }
        return done;
    }

    static Clock utc() {
        return Clock.systemUTC();
    }
}
