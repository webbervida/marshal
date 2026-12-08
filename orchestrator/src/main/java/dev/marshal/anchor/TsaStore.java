package dev.marshal.anchor;

import dev.marshal.util.Json;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * TSA anchors on disk: {@code <dir>/<runId>/<seq>.tsq}, {@code .tsr}, {@code .statement.json} (the
 * exact timestamped bytes) and {@code .meta.json} ({@code {tsa_url}}). Files are written once;
 * storing an anchor for a seq that already has one fails. The genTime is always re-read from the
 * reply, never trusted from a side file.
 */
public final class TsaStore {
    private final Path dir;

    public TsaStore(Path dir) {
        this.dir = dir.toAbsolutePath().normalize();
    }

    public Path path() {
        return dir;
    }

    public TsaAnchor save(TsaAnchor anchor) {
        AnchorStatement s = anchor.statement();
        Path runDir = dir.resolve(s.runId());
        try {
            Files.createDirectories(runDir);
            String base = Long.toString(s.seq());
            Files.write(runDir.resolve(base + ".statement.json"), s.canonicalBytes(), StandardOpenOption.CREATE_NEW);
            Files.write(runDir.resolve(base + ".tsq"), anchor.tsq(), StandardOpenOption.CREATE_NEW);
            Files.write(runDir.resolve(base + ".tsr"), anchor.tsr(), StandardOpenOption.CREATE_NEW);
            Files.writeString(
                    runDir.resolve(base + ".meta.json"),
                    Json.canonical(Map.of("tsa_url", anchor.tsaUrl().toString())),
                    StandardOpenOption.CREATE_NEW);
            return anchor;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot store TSA anchor for " + s.runId() + "@" + s.seq(), e);
        }
    }

    /** Every stored TSA anchor of {@code runId}, unverified, ordered by seq. */
    public List<TsaAnchor> list(String runId) {
        Path runDir = dir.resolve(AnchorStatement.requireAnchorableRunId(runId));
        if (!Files.isDirectory(runDir)) {
            return List.of();
        }
        List<TsaAnchor> anchors = new ArrayList<>();
        try (Stream<Path> files = Files.list(runDir)) {
            for (Path statementFile : files.filter(
                            p -> p.getFileName().toString().endsWith(".statement.json"))
                    .toList()) {
                String base = statementFile.getFileName().toString().replace(".statement.json", "");
                AnchorStatement s = AnchorStatement.parse(Files.readAllBytes(statementFile));
                if (!s.runId().equals(runId) || !Long.toString(s.seq()).equals(base)) {
                    throw new IllegalStateException(
                            statementFile + " carries a statement for " + s.runId() + "@" + s.seq());
                }
                byte[] tsr = Files.readAllBytes(runDir.resolve(base + ".tsr"));
                URI url = URI.create(Json.MAPPER
                        .readTree(runDir.resolve(base + ".meta.json").toFile())
                        .path("tsa_url")
                        .asText());
                anchors.add(new TsaAnchor(
                        Files.readAllBytes(runDir.resolve(base + ".tsq")),
                        tsr,
                        url,
                        TimestampAuthority.genTime(tsr),
                        s));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read TSA anchors of " + runId, e);
        }
        anchors.sort((a, b) -> Long.compare(a.statement().seq(), b.statement().seq()));
        return anchors;
    }

    /** Copies the run's raw anchor files into {@code target}. */
    void copyRun(String runId, Path target) {
        Path runDir = dir.resolve(AnchorStatement.requireAnchorableRunId(runId));
        if (!Files.isDirectory(runDir)) {
            return;
        }
        try (Stream<Path> files = Files.list(runDir)) {
            Files.createDirectories(target);
            for (Path f : files.toList()) {
                Files.copy(f, target.resolve(f.getFileName()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot export TSA anchors of " + runId, e);
        }
    }
}
