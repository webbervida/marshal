package dev.marshal.anchor;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.util.Hashing;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * MANUAL, OPT-IN: timestamps a dummy statement at a real public TSA over the internet. Runs only
 * with {@code MARSHAL_REAL_TSA=1}. Defaults to DigiCert, verified against the system CA bundle;
 * override with {@code MARSHAL_REAL_TSA_URL} and {@code MARSHAL_REAL_TSA_CA}. Only the SHA-256
 * imprint of a statement about a made-up run leaves the machine.
 */
@EnabledIfEnvironmentVariable(named = "MARSHAL_REAL_TSA", matches = "1")
class RealTsaTest {

    @Test
    void aRealTsaTimestampsAndVerifies() {
        URI url = URI.create(System.getenv().getOrDefault("MARSHAL_REAL_TSA_URL", "http://timestamp.digicert.com"));
        Path ca = Path.of(System.getenv().getOrDefault("MARSHAL_REAL_TSA_CA", "/etc/ssl/certs/ca-certificates.crt"));
        AnchorStatement statement =
                new AnchorStatement("real-tsa-check", 1, Hashing.sha256("marshal real TSA check"), Instant.now());

        TsaAnchor anchor = new TimestampAuthority(url, ca).stamp(statement);

        assertThat(TimestampAuthority.verify(anchor, ca)).isNull();
        assertThat(Duration.between(anchor.genTime(), Instant.now()).abs()).isLessThan(Duration.ofMinutes(5));
    }
}
