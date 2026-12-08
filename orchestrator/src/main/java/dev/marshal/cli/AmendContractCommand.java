package dev.marshal.cli;

import dev.marshal.approvals.Approvals;
import dev.marshal.approvals.ArtifactState;
import dev.marshal.approvals.Decision;
import dev.marshal.approvals.HighImpactAction;
import dev.marshal.approvals.KeySigner;
import dev.marshal.approvals.Profile;
import dev.marshal.approvals.Role;
import dev.marshal.approvals.SubmitOutcome;
import dev.marshal.approvals.TrustSet;
import dev.marshal.gateway.PolicyBundle;
import dev.marshal.host.DatabaseEnv;
import dev.marshal.store.JdbcEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Change a frozen contract after a dispute (high-impact action #2). The patch is bound into a signed
 * FROZEN_CONTRACT_CHANGE approval; only a granted approval lets the run apply it (at a safe point) and
 * re-lock the contract. Agents cannot do this: they have no keys and no access to this command.
 */
@Command(
        name = "amend-contract",
        description = "Sign and record a change to a frozen contract (applied by the run, then re-locked).")
final class AmendContractCommand implements Callable<Integer> {

    @Option(names = "--run", required = true)
    String run;

    @Option(
            names = "--patch",
            required = true,
            description = "git patch touching only src/test/java/app/shortlink/contract/")
    Path patch;

    @Option(
            names = "--key",
            required = true,
            description = "your ssh private key (or public key with the private key in ssh-agent)")
    Path key;

    @Option(names = "--principal", required = true)
    String principal;

    @Option(names = "--reason", required = true)
    String reason;

    @Option(names = "--allowed-signers", defaultValue = "${env:MARSHAL_ALLOWED_SIGNERS}")
    Path allowedSigners;

    @Option(names = "--roles", defaultValue = "${env:MARSHAL_ROLES}")
    Path roles;

    @Option(names = "--profile", defaultValue = "normal")
    String profile;

    @Option(names = "--runs-dir", defaultValue = "runs")
    Path runsDir;

    @Override
    public Integer call() throws Exception {
        String text = Files.readString(patch);
        for (String line : text.lines()
                .filter(l -> l.startsWith("+++ ") || l.startsWith("--- "))
                .toList()) {
            String p = line.substring(4).replaceFirst("^[ab]/", "");
            if (!p.equals("/dev/null") && !p.startsWith("src/test/java/app/shortlink/contract/")) {
                throw new IllegalArgumentException("a contract amendment may touch only the contract: " + p);
            }
        }
        var log = new JdbcEventLog(DatabaseEnv.fromEnvironment());
        String graphHash = log.read(run).stream()
                .filter(e -> e.type().equals("engine.RunStarted"))
                .findFirst()
                .map(e -> e.payload().path("graphHash").asText())
                .orElseThrow();
        Path dir = runsDir.resolve(run).resolve("approval").resolve("amend-" + System.currentTimeMillis());
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("contract-amendment.patch"), text);
        ArtifactState state =
                ArtifactState.fromWorkspace(dir, List.of("contract-amendment.patch"), PolicyBundle.hash(), graphHash);
        Approvals approvals =
                new Approvals(log, TrustSet.load(allowedSigners, roles), Profile.fromWire(profile), Clock.systemUTC());
        var req = approvals.request(
                run,
                HighImpactAction.FROZEN_CONTRACT_CHANGE,
                state.digests(),
                state.policyHash(),
                state.graphHash(),
                Role.HUMAN,
                Duration.ofHours(1));
        SubmitOutcome o = approvals.submit(
                run, new KeySigner(key, principal, Clock.systemUTC()).sign(req, Decision.APPROVE, reason), state);
        System.out.println(o);
        if (o instanceof SubmitOutcome.Granted g) {
            log.append(NewEvent.of(
                    run,
                    principal,
                    "contract.amendment.approved",
                    Json.tree(Map.of(
                            "request_id",
                            g.requestId(),
                            "patch",
                            log.putBlob(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                            "reason",
                            reason,
                            "releasable",
                            g.releasable()))));
            System.out.println("approved; the run applies it at its next safe point and re-locks the contract");
            return 0;
        }
        return 1;
    }
}
