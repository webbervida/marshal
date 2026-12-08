package dev.marshal.anchor;

import com.sun.net.httpserver.HttpServer;
import dev.marshal.host.Proc;
import dev.marshal.testing.HostTools;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * A real RFC 3161 TSA on 127.0.0.1 for tests: a throwaway root CA, a TSA certificate with
 * {@code extendedKeyUsage=critical,timeStamping}, {@code openssl ts -reply} behind a JDK HTTP
 * server. No network beyond loopback.
 */
final class LocalTsa implements AutoCloseable {
    private final Path dir;
    private final HttpServer server;
    private volatile int forcedStatus;

    private LocalTsa(Path dir, HttpServer server) {
        this.dir = dir;
        this.server = server;
    }

    static LocalTsa start(Path dir) throws IOException {
        HostTools.assumeInstalled("openssl");
        Proc.of(
                        "openssl",
                        "req",
                        "-x509",
                        "-newkey",
                        "ec",
                        "-pkeyopt",
                        "ec_paramgen_curve:prime256v1",
                        "-nodes",
                        "-keyout",
                        dir.resolve("ca.key").toString(),
                        "-out",
                        dir.resolve("ca.pem").toString(),
                        "-days",
                        "2",
                        "-subj",
                        "/CN=Marshal Test TSA Root",
                        "-addext",
                        "basicConstraints=critical,CA:TRUE",
                        "-addext",
                        "keyUsage=critical,keyCertSign,cRLSign")
                .runChecked();
        Proc.of(
                        "openssl",
                        "req",
                        "-new",
                        "-newkey",
                        "ec",
                        "-pkeyopt",
                        "ec_paramgen_curve:prime256v1",
                        "-nodes",
                        "-keyout",
                        dir.resolve("tsa.key").toString(),
                        "-out",
                        dir.resolve("tsa.csr").toString(),
                        "-subj",
                        "/CN=Marshal Test TSA")
                .runChecked();
        Files.writeString(
                dir.resolve("tsa.ext"),
                "basicConstraints=CA:FALSE\nkeyUsage=critical,digitalSignature\nextendedKeyUsage=critical,timeStamping\n");
        Proc.of(
                        "openssl",
                        "x509",
                        "-req",
                        "-in",
                        dir.resolve("tsa.csr").toString(),
                        "-CA",
                        dir.resolve("ca.pem").toString(),
                        "-CAkey",
                        dir.resolve("ca.key").toString(),
                        "-CAcreateserial",
                        "-out",
                        dir.resolve("tsa.pem").toString(),
                        "-days",
                        "2",
                        "-extfile",
                        dir.resolve("tsa.ext").toString())
                .runChecked();
        Files.writeString(dir.resolve("serial"), "01\n");
        Files.writeString(dir.resolve("tsa.cnf"), """
                [ tsa ]
                default_tsa = test_tsa
                [ test_tsa ]
                serial = %s
                signer_cert = %s
                signer_key = %s
                signer_digest = sha256
                default_policy = 1.3.6.1.4.1.99999.1
                digests = sha256, sha384, sha512
                accuracy = secs:1
                ess_cert_id_alg = sha256
                """.formatted(
                        dir.resolve("serial"), dir.resolve("tsa.pem"), dir.resolve("tsa.key")));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        LocalTsa tsa = new LocalTsa(dir, server);
        server.createContext("/tsa", exchange -> {
            try (exchange) {
                if (tsa.forcedStatus != 0) {
                    exchange.sendResponseHeaders(tsa.forcedStatus, -1);
                    return;
                }
                byte[] reply = tsa.reply(exchange.getRequestBody().readAllBytes());
                exchange.getResponseHeaders().set("Content-Type", "application/timestamp-reply");
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        server.start();
        return tsa;
    }

    /** A TSA trust root that did not issue this TSA's certificate. */
    static Path unrelatedCa(Path dir) {
        Path ca = dir.resolve("other-ca.pem");
        Proc.of(
                        "openssl",
                        "req",
                        "-x509",
                        "-newkey",
                        "ec",
                        "-pkeyopt",
                        "ec_paramgen_curve:prime256v1",
                        "-nodes",
                        "-keyout",
                        dir.resolve("other-ca.key").toString(),
                        "-out",
                        ca.toString(),
                        "-days",
                        "2",
                        "-subj",
                        "/CN=Unrelated Root")
                .runChecked();
        return ca;
    }

    URI url() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/tsa");
    }

    Path caFile() {
        return dir.resolve("ca.pem");
    }

    /** Makes the server answer every request with {@code status} (0 restores normal service). */
    void failWith(int status) {
        forcedStatus = status;
    }

    private synchronized byte[] reply(byte[] tsq) throws IOException {
        Path query = dir.resolve(UUID.randomUUID() + ".tsq");
        Path reply = dir.resolve(UUID.randomUUID() + ".tsr");
        Files.write(query, tsq);
        Proc.of(
                        "openssl",
                        "ts",
                        "-reply",
                        "-config",
                        dir.resolve("tsa.cnf").toString(),
                        "-queryfile",
                        query.toString(),
                        "-out",
                        reply.toString())
                .runChecked();
        return Files.readAllBytes(reply);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
