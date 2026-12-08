package dev.marshal.approvals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.approvals.SubmitOutcome.Granted;
import dev.marshal.approvals.SubmitOutcome.Invalid;
import dev.marshal.approvals.SubmitOutcome.Rejected;
import dev.marshal.host.Proc;
import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.testing.MutableClock;
import dev.marshal.util.Hashing;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** End-to-end approval rules with real ssh-keygen signatures over an in-memory log. */
class ApprovalsTest {

    @TempDir
    static Path keysDir;

    static TrustFixture fx;

    static final String SPEC = Hashing.sha256("spec v1");
    static final String POLICY = Hashing.sha256("policy");
    static final String GRAPH = Hashing.sha256("graph");
    static final ArtifactState CURRENT = ArtifactState.of(Map.of("contract/spec.yaml", SPEC), POLICY, GRAPH);

    final MutableClock clock = new MutableClock(Instant.now().truncatedTo(ChronoUnit.SECONDS));
    final EventLog log = new InMemoryEventLog(clock);
    final String run = "run-" + UUID.randomUUID();

    @BeforeAll
    static void keys() throws IOException {
        fx = TrustFixture.create(keysDir);
    }

    Approvals approvals(Profile profile) {
        return new Approvals(log, fx.trust(), profile, clock);
    }

    ApprovalRequest request(Approvals a, HighImpactAction action, Role required) {
        return a.request(run, action, CURRENT.digests(), POLICY, GRAPH, required, Duration.ofHours(1));
    }

    SignedApproval approve(ApprovalRequest r, String principal) {
        return fx.sign(ApprovalPayload.forRequest(r, Decision.APPROVE, "", principal, clock.instant()), principal);
    }

    static InvalidReason invalidReason(SubmitOutcome outcome) {
        assertThat(outcome).isInstanceOf(Invalid.class);
        return ((Invalid) outcome).reason();
    }

    Event last() {
        return log.head(run).orElseThrow();
    }

    @Test
    void humanApprovalIsGrantedReleasableAndRecordedWithTheTrustSetHash() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        assertThat(a.status(run, r.requestId())).contains(ApprovalStatus.PENDING);

        SubmitOutcome outcome = a.submit(run, approve(r, TrustFixture.HUMAN), CURRENT);

        assertThat(outcome).isEqualTo(new Granted(r.requestId(), TrustFixture.HUMAN, Role.HUMAN, true));
        assertThat(a.status(run, r.requestId())).contains(ApprovalStatus.GRANTED);
        Event e = last();
        assertThat(e.type()).isEqualTo("approval.granted");
        assertThat(e.actor()).isEqualTo("human:" + TrustFixture.HUMAN);
        JsonNode p = e.payload();
        assertThat(p.get("trust_set_hash").asText()).isEqualTo(fx.trust().hash());
        assertThat(p.get("releasable").asBoolean()).isTrue();
        assertThat(p.get("signed_payload").get("nonce").asText()).isEqualTo(r.nonce());
    }

    @Test
    void theRequestedEventRoundTripsAndCarriesA32ByteNonce() {
        ApprovalRequest r = request(approvals(Profile.NORMAL), HighImpactAction.DEPENDENCY_CHANGE, Role.HUMAN);
        Event e = last();
        assertThat(e.type()).isEqualTo("approval.requested");
        assertThat(ApprovalRequest.fromPayload(run, e.payload())).isEqualTo(r);
        assertThat(r.nonce()).hasSize(64);
    }

    @Test
    void aUsedNonceIsNeverAcceptedAgain() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        SignedApproval signed = approve(r, TrustFixture.HUMAN);
        assertThat(a.submit(run, signed, CURRENT)).isInstanceOf(Granted.class);

        assertThat(invalidReason(a.submit(run, signed, CURRENT))).isEqualTo(InvalidReason.REPLAY);
        assertThat(last().type()).isEqualTo("approval.invalid");
        assertThat(a.status(run, r.requestId())).contains(ApprovalStatus.GRANTED);
    }

    @Test
    void aRejectionIsFinal() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.BREAKING_API_CHANGE, Role.HUMAN);
        SignedApproval no = fx.sign(
                ApprovalPayload.forRequest(r, Decision.REJECT, "breaks clients", TrustFixture.HUMAN, clock.instant()),
                TrustFixture.HUMAN);

        assertThat(a.submit(run, no, CURRENT)).isInstanceOf(Rejected.class);
        assertThat(last().type()).isEqualTo("approval.rejected");
        assertThat(invalidReason(a.submit(run, approve(r, TrustFixture.HUMAN), CURRENT)))
                .isEqualTo(InvalidReason.REPLAY);
        assertThat(a.status(run, r.requestId())).contains(ApprovalStatus.REJECTED);
    }

    @Test
    void anyChangeToTheSignedPayloadBreaksTheSignature() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        SignedApproval signed = approve(r, TrustFixture.HUMAN);
        ApprovalPayload p = signed.payload();
        ApprovalPayload edited = new ApprovalPayload(
                p.action(),
                p.digests(),
                p.policyHash(),
                p.graphHash(),
                p.runId(),
                p.requestId(),
                p.nonce(),
                p.utcTime(),
                p.decision(),
                "edited after signing",
                p.principal());

        assertThat(invalidReason(a.submit(run, new SignedApproval(edited, signed.signature()), CURRENT)))
                .isEqualTo(InvalidReason.BAD_SIGNATURE);
        assertThat(a.status(run, r.requestId())).contains(ApprovalStatus.PENDING);
    }

    @Test
    void aKeyCannotSignForAnotherPrincipal() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        ApprovalPayload claimsAlice =
                ApprovalPayload.forRequest(r, Decision.APPROVE, "", TrustFixture.HUMAN, clock.instant());

        assertThat(invalidReason(a.submit(run, fx.sign(claimsAlice, TrustFixture.MALLORY), CURRENT)))
                .isEqualTo(InvalidReason.BAD_SIGNATURE);
    }

    @Test
    void aSignatureFromAnotherNamespaceIsRefused() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        ApprovalPayload p = ApprovalPayload.forRequest(r, Decision.APPROVE, "", TrustFixture.HUMAN, clock.instant());
        String gitSignature = Proc.of(
                        "ssh-keygen",
                        "-Y",
                        "sign",
                        "-f",
                        fx.key(TrustFixture.HUMAN).toString(),
                        "-n",
                        "git")
                .withStdin(p.canonicalBytes())
                .runChecked()
                .stdoutText();

        assertThat(invalidReason(a.submit(run, new SignedApproval(p, gitSignature), CURRENT)))
                .isEqualTo(InvalidReason.BAD_SIGNATURE);
    }

    @Test
    void aPrincipalWithoutARoleIsRefusedEvenWithAValidKey() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);

        assertThat(invalidReason(a.submit(run, approve(r, TrustFixture.MALLORY), CURRENT)))
                .isEqualTo(InvalidReason.UNKNOWN_PRINCIPAL);
    }

    @Test
    void anExpiredRequestCannotBeDecided() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        SignedApproval signed = approve(r, TrustFixture.HUMAN);
        clock.advance(Duration.ofHours(1));

        assertThat(a.status(run, r.requestId())).contains(ApprovalStatus.EXPIRED);
        assertThat(invalidReason(a.submit(run, signed, CURRENT))).isEqualTo(InvalidReason.EXPIRED);
        assertThat(a.pending(run, r.requestId())).isEmpty();
    }

    @Test
    void aSignatureTimeFromTheFutureIsRefused() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        SignedApproval future = fx.sign(
                ApprovalPayload.forRequest(
                        r,
                        Decision.APPROVE,
                        "",
                        TrustFixture.HUMAN,
                        clock.instant().plus(Duration.ofMinutes(30))),
                TrustFixture.HUMAN);

        assertThat(invalidReason(a.submit(run, future, CURRENT))).isEqualTo(InvalidReason.BAD_TIME);
    }

    @Test
    void anArtifactChangeBeforeSubmissionVoidsTheSignature() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        SignedApproval signed = approve(r, TrustFixture.HUMAN);

        ArtifactState specChanged =
                ArtifactState.of(Map.of("contract/spec.yaml", Hashing.sha256("spec v2")), POLICY, GRAPH);
        ArtifactState policyChanged = ArtifactState.of(CURRENT.digests(), Hashing.sha256("policy v2"), GRAPH);
        ArtifactState graphChanged = ArtifactState.of(CURRENT.digests(), POLICY, Hashing.sha256("graph v2"));
        for (ArtifactState changed : new ArtifactState[] {specChanged, policyChanged, graphChanged}) {
            assertThat(invalidReason(a.submit(run, signed, changed))).isEqualTo(InvalidReason.STALE);
        }
        assertThat(a.submit(run, signed, CURRENT)).isInstanceOf(Granted.class);
    }

    @Test
    void signedContentMustMatchTheRequest() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        ApprovalPayload otherAction = new ApprovalPayload(
                HighImpactAction.RELEASE_SIGNOFF,
                r.digests(),
                POLICY,
                GRAPH,
                run,
                r.requestId(),
                r.nonce(),
                clock.instant(),
                Decision.APPROVE,
                "",
                TrustFixture.HUMAN);
        ApprovalPayload otherNonce = new ApprovalPayload(
                r.action(),
                r.digests(),
                POLICY,
                GRAPH,
                run,
                r.requestId(),
                "ab".repeat(32),
                clock.instant(),
                Decision.APPROVE,
                "",
                TrustFixture.HUMAN);
        ApprovalPayload otherRun = new ApprovalPayload(
                r.action(),
                r.digests(),
                POLICY,
                GRAPH,
                "run-other",
                r.requestId(),
                r.nonce(),
                clock.instant(),
                Decision.APPROVE,
                "",
                TrustFixture.HUMAN);
        ApprovalPayload noSuchRequest = new ApprovalPayload(
                r.action(),
                r.digests(),
                POLICY,
                GRAPH,
                run,
                "apr-nope",
                r.nonce(),
                clock.instant(),
                Decision.APPROVE,
                "",
                TrustFixture.HUMAN);

        assertThat(invalidReason(a.submit(run, fx.sign(otherAction, TrustFixture.HUMAN), CURRENT)))
                .isEqualTo(InvalidReason.REQUEST_MISMATCH);
        assertThat(invalidReason(a.submit(run, fx.sign(otherNonce, TrustFixture.HUMAN), CURRENT)))
                .isEqualTo(InvalidReason.NONCE_MISMATCH);
        assertThat(invalidReason(a.submit(run, fx.sign(otherRun, TrustFixture.HUMAN), CURRENT)))
                .isEqualTo(InvalidReason.RUN_MISMATCH);
        assertThat(invalidReason(a.submit(run, fx.sign(noSuchRequest, TrustFixture.HUMAN), CURRENT)))
                .isEqualTo(InvalidReason.UNKNOWN_REQUEST);
        assertThat(a.status(run, r.requestId())).contains(ApprovalStatus.PENDING);
    }

    @Test
    void platformApprovalNeedsAPlatformApprover() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest r = request(a, HighImpactAction.POLICY_OVERRIDE, Role.PLATFORM_APPROVER);

        assertThat(invalidReason(a.submit(run, approve(r, TrustFixture.HUMAN), CURRENT)))
                .isEqualTo(InvalidReason.ROLE_NOT_PERMITTED);
        assertThat(a.submit(run, approve(r, TrustFixture.PLATFORM), CURRENT))
                .isEqualTo(new Granted(r.requestId(), TrustFixture.PLATFORM, Role.PLATFORM_APPROVER, true));
    }

    @Test
    void demoKeysCountOnlyUnderTheDemoProfileAndAreNeverReleasable() {
        ApprovalRequest r1 = request(approvals(Profile.NORMAL), HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        assertThat(invalidReason(approvals(Profile.NORMAL).submit(run, approve(r1, TrustFixture.DEMO), CURRENT)))
                .isEqualTo(InvalidReason.ROLE_NOT_PERMITTED);
        assertThat(invalidReason(approvals(Profile.CI).submit(run, approve(r1, TrustFixture.DEMO), CURRENT)))
                .isEqualTo(InvalidReason.ROLE_NOT_PERMITTED);

        assertThat(approvals(Profile.DEMO).submit(run, approve(r1, TrustFixture.DEMO), CURRENT))
                .isEqualTo(new Granted(r1.requestId(), TrustFixture.DEMO, Role.DEMO_HUMAN, false));
        assertThat(last().actor()).isEqualTo("demo:" + TrustFixture.DEMO);
        assertThat(last().payload().get("releasable").asBoolean()).isFalse();
    }

    @Test
    void aScriptedKeyCanSignOffAReleaseOnlyUnderCiAndNeverReleasably() {
        ApprovalRequest r = request(approvals(Profile.NORMAL), HighImpactAction.RELEASE_SIGNOFF, Role.HUMAN);
        for (Profile p : new Profile[] {Profile.NORMAL, Profile.DEMO}) {
            assertThat(invalidReason(approvals(p).submit(run, approve(r, TrustFixture.CI), CURRENT)))
                    .as("profile %s", p)
                    .isEqualTo(InvalidReason.ROLE_NOT_PERMITTED);
        }

        assertThat(approvals(Profile.CI).submit(run, approve(r, TrustFixture.CI), CURRENT))
                .isEqualTo(new Granted(r.requestId(), TrustFixture.CI, Role.CI_SCRIPTED_NOT_HUMAN, false));
        assertThat(last().actor()).isEqualTo("ci:" + TrustFixture.CI);
    }

    @Test
    void voidIfStaleVoidsOnlyApprovalsWhoseArtifactsChanged() {
        Approvals a = approvals(Profile.NORMAL);
        ApprovalRequest spec = request(a, HighImpactAction.SPEC_CONTRACT_APPROVAL, Role.HUMAN);
        String lockHash = Hashing.sha256("lockfile");
        ApprovalRequest deps = a.request(
                run,
                HighImpactAction.DEPENDENCY_CHANGE,
                Map.of("pom.xml", lockHash),
                POLICY,
                GRAPH,
                Role.HUMAN,
                Duration.ofHours(1));
        a.submit(run, approve(spec, TrustFixture.HUMAN), CURRENT);
        a.submit(run, approve(deps, TrustFixture.HUMAN), ArtifactState.of(Map.of("pom.xml", lockHash), POLICY, GRAPH));

        ArtifactState now = ArtifactState.of(
                Map.of("contract/spec.yaml", Hashing.sha256("spec v2"), "pom.xml", lockHash), POLICY, GRAPH);
        assertThat(a.voidIfStale(run, now)).containsExactly(spec.requestId());
        assertThat(last().type()).isEqualTo("approval.voided");
        assertThat(last().payload().get("changed").get(0).asText()).isEqualTo("digest:contract/spec.yaml");

        assertThat(a.status(run, spec.requestId())).contains(ApprovalStatus.VOIDED);
        assertThat(a.status(run, deps.requestId())).contains(ApprovalStatus.GRANTED);
        assertThat(a.voidIfStale(run, now)).isEmpty();
    }

    @Test
    void statusIsAProjectionOfTheLogAlone() {
        Approvals first = approvals(Profile.NORMAL);
        ApprovalRequest r = request(first, HighImpactAction.DESTRUCTIVE_MIGRATION, Role.HUMAN);
        first.submit(run, approve(r, TrustFixture.HUMAN), CURRENT);

        Approvals restarted = new Approvals(log, fx.trust(), Profile.NORMAL, clock);
        assertThat(restarted.status(run, r.requestId())).contains(ApprovalStatus.GRANTED);
        assertThat(restarted.status(run, "apr-unknown")).isEmpty();
    }

    @Test
    void aRejectionWithoutAReasonCannotBeBuilt() {
        ApprovalRequest r = request(approvals(Profile.NORMAL), HighImpactAction.BUDGET_EXTENSION, Role.HUMAN);
        assertThatThrownBy(
                        () -> ApprovalPayload.forRequest(r, Decision.REJECT, " ", TrustFixture.HUMAN, clock.instant()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRequestCannotDemandADemoOrScriptedRole() {
        Approvals a = approvals(Profile.DEMO);
        assertThatThrownBy(() -> request(a, HighImpactAction.RELEASE_SIGNOFF, Role.DEMO_HUMAN))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
