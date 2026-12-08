package dev.marshal.approvals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.marshal.approvals.ApprovalLedger.Entry;
import dev.marshal.approvals.SubmitOutcome.Granted;
import dev.marshal.approvals.SubmitOutcome.Invalid;
import dev.marshal.approvals.SubmitOutcome.Rejected;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Hashing;
import dev.marshal.util.Json;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Requests, judges and voids approvals, recording every step in the run's {@link EventLog}.
 *
 * <p>{@link #submit} is fail-closed: a decision is recorded as granted or rejected only if every
 * check passes, in this order: the payload names this run; the request exists and is still pending
 * (a nonce is never accepted twice); the nonce, action, digests, policy hash and graph hash are
 * the request's; the request has not expired; the signed time is plausible; the principal has a
 * role in the trust set; the signature verifies; the caller's <em>current</em> artifact state still
 * matches the request; and the active {@link Profile} admits the principal's role. Anything else
 * is recorded as {@code approval.invalid} with the first failing reason.
 *
 * <p>Submissions through one instance are serialised. Across processes, the log decides: {@link
 * ApprovalLedger} honours only the first decision per request.
 */
public final class Approvals {

    /** Tolerated clock difference between the signer and this process. */
    static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

    private static final String ORCHESTRATOR = "orchestrator";

    private final EventLog log;
    private final TrustSet trust;
    private final Profile profile;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    /** Verification results by (payload hash, signature): ssh-keygen runs once per recorded decision. */
    private final Map<String, Boolean> verified = new ConcurrentHashMap<>();

    public Approvals(EventLog log, TrustSet trust, Profile profile, Clock clock) {
        this.log = Objects.requireNonNull(log, "log");
        this.trust = Objects.requireNonNull(trust, "trust");
        this.profile = Objects.requireNonNull(profile, "profile");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Opens a request that expires {@code ttl} from now, and records {@code approval.requested}. */
    public ApprovalRequest request(
            String runId,
            HighImpactAction action,
            Map<String, String> digests,
            String policyHash,
            String graphHash,
            Role requiredRole,
            Duration ttl) {
        byte[] nonce = new byte[32];
        random.nextBytes(nonce);
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        ApprovalRequest request = new ApprovalRequest(
                "apr-" + UUID.randomUUID(),
                runId,
                action,
                new TreeMap<>(digests),
                policyHash,
                graphHash,
                HexFormat.of().formatHex(nonce),
                now,
                now.plus(ttl),
                requiredRole);
        log.append(NewEvent.of(runId, ORCHESTRATOR, ApprovalLedger.REQUESTED, request.toPayload()));
        return request;
    }

    /** The request if it is currently {@link ApprovalStatus#PENDING}. */
    public Optional<ApprovalRequest> pending(String runId, String requestId) {
        return ApprovalLedger.project(vetted(log.read(runId)))
                .entry(requestId)
                .filter(e -> e.statusAt(clock.instant()) == ApprovalStatus.PENDING)
                .map(Entry::request);
    }

    /** The request's status derived from the log now, or empty if the run never requested it. */
    public Optional<ApprovalStatus> status(String runId, String requestId) {
        return ApprovalLedger.project(vetted(log.read(runId))).entry(requestId).map(e -> e.statusAt(clock.instant()));
    }

    /** Judges {@code signed} against the trust set, the log and {@code current}; records the outcome. */
    public synchronized SubmitOutcome submit(String runId, SignedApproval signed, ArtifactState current) {
        Objects.requireNonNull(current, "current");
        ApprovalPayload p = signed.payload();
        Optional<Invalid> invalid = firstFailure(runId, signed, current);
        if (invalid.isPresent()) {
            ObjectNode n = Json.MAPPER.createObjectNode();
            n.put("request_id", p.requestId());
            n.put("reason", invalid.get().reason().name());
            n.put("detail", invalid.get().detail());
            n.put("principal", p.principal());
            n.put("nonce", p.nonce());
            n.put("payload_sha256", Hashing.sha256(p.canonicalBytes()));
            n.put("trust_set_hash", trust.hash());
            n.put("profile", profile.wire());
            log.append(NewEvent.of(runId, ORCHESTRATOR, ApprovalLedger.INVALID, n));
            return invalid.get();
        }
        Role role = trust.roleOf(p.principal()).orElseThrow();
        boolean approve = p.decision() == Decision.APPROVE;
        boolean releasable = approve && role.releasable();
        ObjectNode n = Json.MAPPER.createObjectNode();
        n.put("request_id", p.requestId());
        n.put("principal", p.principal());
        n.put("role", role.name());
        n.put("profile", profile.wire());
        n.put("releasable", releasable);
        n.set("signed_payload", p.toJson());
        n.put("signature", signed.signature());
        n.put("payload_sha256", Hashing.sha256(p.canonicalBytes()));
        n.put("trust_set_hash", trust.hash());
        log.append(NewEvent.of(
                runId, role.actor(p.principal()), approve ? ApprovalLedger.GRANTED : ApprovalLedger.REJECTED, n));
        return approve
                ? new Granted(p.requestId(), p.principal(), role, releasable)
                : new Rejected(p.requestId(), p.principal(), role, p.reason());
    }

    /**
     * Records {@code approval.voided} for every pending or granted request of the run that {@code
     * current} no longer matches, and returns their ids.
     */
    public synchronized List<String> voidIfStale(String runId, ArtifactState current) {
        List<String> voided = new ArrayList<>();
        for (Entry e : ApprovalLedger.project(vetted(log.read(runId))).entries()) {
            ApprovalStatus status = e.statusAt(clock.instant());
            List<String> changed = current.staleAgainst(e.request());
            if ((status == ApprovalStatus.GRANTED || status == ApprovalStatus.PENDING) && !changed.isEmpty()) {
                ObjectNode n = Json.MAPPER.createObjectNode();
                n.put("request_id", e.request().requestId());
                n.put("previous_status", status.name());
                n.set("changed", Json.tree(changed));
                log.append(NewEvent.of(runId, ORCHESTRATOR, ApprovalLedger.VOIDED, n));
                voided.add(e.request().requestId());
            }
        }
        return voided;
    }

    /**
     * The run's events without the recorded decisions ({@code approval.granted} / {@code approval.rejected})
     * that this trust set and profile do not admit. A decision in the log is only a claim: whoever wrote it may
     * have used another trust set, another profile, or no signature at all. So every reader re-checks it against
     * the trust set and profile it was constructed with (the run's own), and a decision that fails is ignored,
     * as if it had never been written: the gate keeps waiting and a valid decision can still be submitted.
     */
    public List<Event> vetted(List<Event> events) {
        Map<String, ApprovalRequest> requests = new java.util.HashMap<>();
        List<Event> out = new ArrayList<>(events.size());
        for (Event e : events) {
            switch (e.type()) {
                case ApprovalLedger.REQUESTED -> {
                    ApprovalRequest r = ApprovalRequest.fromPayload(e.runId(), e.payload());
                    requests.putIfAbsent(r.requestId(), r);
                    out.add(e);
                }
                case ApprovalLedger.GRANTED, ApprovalLedger.REJECTED -> {
                    if (admits(e, requests.get(e.payload().path("request_id").asText("")))) {
                        out.add(e);
                    }
                }
                default -> out.add(e);
            }
        }
        return out;
    }

    /** Whether a recorded decision is signed, by a principal this trust set admits, for exactly {@code request}. */
    private boolean admits(Event e, ApprovalRequest request) {
        if (request == null) {
            return false;
        }
        JsonNode n = e.payload();
        JsonNode signedPayload = n.path("signed_payload");
        String signature = n.path("signature").asText("");
        String principal = n.path("principal").asText("");
        Decision decision = e.type().equals(ApprovalLedger.GRANTED) ? Decision.APPROVE : Decision.REJECT;
        ApprovalPayload p;
        try {
            if (!signedPayload.path("decision").asText("").equals(decision.wire())
                    || !signedPayload.path("principal").asText("").equals(principal)) {
                return false;
            }
            // Rebuild what must have been signed from the REQUEST as recorded, not from the claim: the signature then
            // binds the decision to this request's run, nonce, digests, policy and graph.
            p = ApprovalPayload.forRequest(
                    request,
                    decision,
                    signedPayload.path("reason").asText(""),
                    principal,
                    Instant.parse(signedPayload.path("utc_time").asText()));
        } catch (RuntimeException malformed) {
            return false;
        }
        if (p.utcTime().isBefore(request.requestedAt().minus(CLOCK_SKEW))
                || p.utcTime().isAfter(request.expiresAt().plus(CLOCK_SKEW))) {
            return false;
        }
        Optional<Role> role = trust.roleOf(principal);
        if (role.isEmpty() || !profile.admits(role.get(), request.requiredRole())) {
            return false;
        }
        byte[] message = p.canonicalBytes();
        String key = trust.hash() + ":" + Hashing.sha256(message) + ":"
                + Hashing.sha256(signature.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return verified.computeIfAbsent(
                key,
                k -> SshSignatures.verify(trust.allowedSigners(), principal, message, signature)
                        .valid());
    }

    /** The trust set decisions are judged against. */
    public TrustSet trust() {
        return trust;
    }

    /** The profile decisions are judged under. */
    public Profile profile() {
        return profile;
    }

    /**
     * Voids a request that is still pending because the node it was opened for has moved on (a new attempt after a
     * stop and resume, a rework or a re-plan opened a newer request). A signature on the old request can then never
     * decide the newer one, whose artifacts the signer never saw.
     */
    public synchronized boolean voidSuperseded(String runId, String requestId, String supersededBy) {
        Optional<ApprovalStatus> status = status(runId, requestId);
        if (status.filter(st -> st == ApprovalStatus.PENDING || st == ApprovalStatus.EXPIRED)
                .isEmpty()) {
            return false;
        }
        ObjectNode n = Json.MAPPER.createObjectNode();
        n.put("request_id", requestId);
        n.put("previous_status", status.get().name());
        n.set("changed", Json.tree(List.of("superseded by " + supersededBy)));
        log.append(NewEvent.of(runId, ORCHESTRATOR, ApprovalLedger.VOIDED, n));
        return true;
    }

    private Optional<Invalid> firstFailure(String runId, SignedApproval signed, ArtifactState current) {
        ApprovalPayload p = signed.payload();
        if (!p.runId().equals(runId)) {
            return fail(p, InvalidReason.RUN_MISMATCH, "payload names run " + p.runId());
        }
        Instant now = clock.instant();
        Optional<Entry> found = ApprovalLedger.project(vetted(log.read(runId))).entry(p.requestId());
        if (found.isEmpty()) {
            return fail(p, InvalidReason.UNKNOWN_REQUEST, "no such request in run " + runId);
        }
        ApprovalRequest request = found.get().request();
        ApprovalStatus status = found.get().statusAt(now);
        if (status != ApprovalStatus.PENDING && status != ApprovalStatus.EXPIRED) {
            return fail(p, InvalidReason.REPLAY, "request is already " + status);
        }
        if (!p.nonce().equals(request.nonce())) {
            return fail(p, InvalidReason.NONCE_MISMATCH, "nonce does not match the request");
        }
        if (p.action() != request.action()
                || !p.digests().equals(request.digests())
                || !p.policyHash().equals(request.policyHash())
                || !p.graphHash().equals(request.graphHash())) {
            return fail(p, InvalidReason.REQUEST_MISMATCH, "signed content differs from the request");
        }
        if (status == ApprovalStatus.EXPIRED) {
            return fail(p, InvalidReason.EXPIRED, "request expired at " + request.expiresAt());
        }
        if (p.utcTime().isBefore(request.requestedAt().minus(CLOCK_SKEW))
                || p.utcTime().isAfter(now.plus(CLOCK_SKEW))) {
            return fail(
                    p,
                    InvalidReason.BAD_TIME,
                    "signed at " + p.utcTime() + ", requested at " + request.requestedAt() + ", now " + now);
        }
        Optional<Role> role = trust.roleOf(p.principal());
        if (role.isEmpty()) {
            return fail(p, InvalidReason.UNKNOWN_PRINCIPAL, p.principal() + " has no role in the trust set");
        }
        SshSignatures.Check check =
                SshSignatures.verify(trust.allowedSigners(), p.principal(), p.canonicalBytes(), signed.signature());
        if (!check.valid()) {
            return fail(p, InvalidReason.BAD_SIGNATURE, check.detail());
        }
        List<String> changed = current.staleAgainst(request);
        if (!changed.isEmpty()) {
            return fail(p, InvalidReason.STALE, "changed since the request: " + String.join(", ", changed));
        }
        if (!profile.admits(role.get(), request.requiredRole())) {
            return fail(
                    p,
                    InvalidReason.ROLE_NOT_PERMITTED,
                    role.get() + " cannot satisfy " + request.requiredRole() + " for " + request.action()
                            + " under profile " + profile.wire());
        }
        return Optional.empty();
    }

    private static Optional<Invalid> fail(ApprovalPayload p, InvalidReason reason, String detail) {
        return Optional.of(new Invalid(p.requestId(), reason, detail));
    }
}
