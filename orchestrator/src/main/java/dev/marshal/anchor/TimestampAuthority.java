package dev.marshal.anchor;

import dev.marshal.host.Proc;
import dev.marshal.host.ProcResult;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An RFC 3161 Time Stamping Authority client. {@code openssl ts} builds the query (SHA-256
 * imprint, random nonce, TSA certificate requested) and checks the reply; {@link HttpClient}
 * carries it. Only the imprint, never the statement, is sent.
 *
 * <p>Every reply is verified against {@code caFile} before it is accepted, so a misconfigured or
 * impostor TSA produces an error (and hence {@code anchor.pending}), never a worthless anchor.
 */
public final class TimestampAuthority {
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(30);
    private static final Pattern GEN_TIME =
            Pattern.compile("Time stamp: ([A-Z][a-z]{2}) +(\\d{1,2}) (\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?) (\\d{4}) GMT");
    private static final DateTimeFormatter OPENSSL_TIME = new DateTimeFormatterBuilder()
            .appendPattern("MMM d HH:mm:ss")
            .optionalStart()
            .appendFraction(ChronoField.NANO_OF_SECOND, 1, 9, true)
            .optionalEnd()
            .appendPattern(" yyyy")
            .toFormatter(Locale.ENGLISH);

    private final URI url;
    private final Path caFile;
    private final HttpClient http;

    /** @param caFile PEM trust anchors (and any intermediates) for the TSA's signing certificate */
    public TimestampAuthority(URI url, Path caFile) {
        this.url = Objects.requireNonNull(url, "url");
        this.caFile = Objects.requireNonNull(caFile, "caFile");
        this.http = HttpClient.newBuilder()
                .connectTimeout(HTTP_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * Timestamps {@code statement} and returns the verified anchor.
     *
     * @throws TsaException if the TSA is unreachable, refuses, or replies with anything that does
     *     not verify against the query and the CA file
     */
    public TsaAnchor stamp(AnchorStatement statement) {
        try (Workdir dir = Workdir.create()) {
            Path data = dir.write("statement.json", statement.canonicalBytes());
            byte[] tsq = Proc.of("openssl", "ts", "-query", "-data", data.toString(), "-sha256", "-cert")
                    .runChecked()
                    .stdout();
            byte[] tsr = post(tsq);
            TsaAnchor anchor = new TsaAnchor(tsq, tsr, url, genTime(tsr), statement);
            String problem = verify(anchor, caFile);
            if (problem != null) {
                throw new TsaException("reply from " + url + " does not verify: " + problem);
            }
            return anchor;
        }
    }

    /**
     * Verifies that {@code anchor.tsr} is a TSA signature chaining to {@code caFile}, answers
     * {@code anchor.tsq} (imprint and nonce), and covers exactly the statement's canonical bytes.
     *
     * @return null if all hold, else openssl's explanation
     */
    public static String verify(TsaAnchor anchor, Path caFile) {
        try (Workdir dir = Workdir.create()) {
            Path tsq = dir.write("q.tsq", anchor.tsq());
            Path tsr = dir.write("r.tsr", anchor.tsr());
            Path data = dir.write("statement.json", anchor.statement().canonicalBytes());
            String ca = caFile.toAbsolutePath().toString();
            for (Proc check : new Proc[] {
                Proc.of("openssl", "ts", "-verify", "-in", tsr.toString(), "-queryfile", tsq.toString(), "-CAfile", ca),
                Proc.of("openssl", "ts", "-verify", "-in", tsr.toString(), "-data", data.toString(), "-CAfile", ca)
            }) {
                ProcResult r = check.run();
                if (!r.succeeded() || !r.stdoutText().contains("Verification: OK")) {
                    return (r.stdoutText() + r.stderr()).strip();
                }
            }
            return null;
        }
    }

    /** The genTime inside a DER timestamp reply. */
    static Instant genTime(byte[] tsr) {
        try (Workdir dir = Workdir.create()) {
            Path file = dir.write("r.tsr", tsr);
            String text = Proc.of("openssl", "ts", "-reply", "-in", file.toString(), "-text")
                    .runChecked()
                    .stdoutText();
            Matcher m = GEN_TIME.matcher(text);
            if (!m.find()) {
                throw new TsaException("timestamp reply has no genTime: " + text.strip());
            }
            String normalised = m.group(1) + " " + m.group(2) + " " + m.group(3) + " " + m.group(4);
            return LocalDateTime.parse(normalised, OPENSSL_TIME).toInstant(ZoneOffset.UTC);
        }
    }

    private byte[] post(byte[] tsq) {
        HttpRequest request = HttpRequest.newBuilder(url)
                .timeout(HTTP_TIMEOUT)
                .header("Content-Type", "application/timestamp-query")
                .header("Accept", "application/timestamp-reply")
                .POST(HttpRequest.BodyPublishers.ofByteArray(tsq))
                .build();
        HttpResponse<byte[]> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new TsaException("cannot reach TSA " + url + ": " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TsaException("interrupted while waiting for TSA " + url, e);
        }
        if (response.statusCode() != 200) {
            throw new TsaException("TSA " + url + " answered HTTP " + response.statusCode());
        }
        return response.body();
    }

    /** A private temporary directory, removed on close. */
    private record Workdir(Path path) implements AutoCloseable {
        static Workdir create() {
            try {
                return new Workdir(Files.createTempDirectory("marshal-tsa-"));
            } catch (IOException e) {
                throw new UncheckedIOException("cannot create a temporary directory", e);
            }
        }

        Path write(String name, byte[] bytes) {
            try {
                return Files.write(path.resolve(name), bytes);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot write " + name, e);
            }
        }

        @Override
        public void close() {
            try (var files = Files.list(path)) {
                for (Path p : files.toList()) {
                    Files.deleteIfExists(p);
                }
                Files.deleteIfExists(path);
            } catch (IOException e) {
                throw new UncheckedIOException("cannot remove " + path, e);
            }
        }
    }
}
