package dev.marshal.anchor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.util.Hashing;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** RFC 3161 round trips against a local openssl TSA. */
class TimestampAuthorityTest {

    @TempDir
    static Path dir;

    static LocalTsa tsa;

    final AnchorStatement statement = new AnchorStatement("run-1", 7, Hashing.sha256("head"), Instant.now());

    @BeforeAll
    static void startTsa() throws IOException {
        tsa = LocalTsa.start(dir);
    }

    @AfterAll
    static void stopTsa() {
        if (tsa != null) {
            tsa.close();
        }
    }

    @Test
    void aStampVerifiesAndCarriesTheTsaGenTime() {
        TsaAnchor anchor = new TimestampAuthority(tsa.url(), tsa.caFile()).stamp(statement);

        assertThat(TimestampAuthority.verify(anchor, tsa.caFile())).isNull();
        assertThat(Duration.between(anchor.genTime(), Instant.now()).abs()).isLessThan(Duration.ofMinutes(1));
        assertThat(anchor.statement()).isEqualTo(statement);
    }

    @Test
    void aStampDoesNotVerifyForAnyOtherStatement() {
        TsaAnchor anchor = new TimestampAuthority(tsa.url(), tsa.caFile()).stamp(statement);
        AnchorStatement other = new AnchorStatement("run-1", 7, Hashing.sha256("forged head"), statement.at());
        TsaAnchor swapped = new TsaAnchor(anchor.tsq(), anchor.tsr(), anchor.tsaUrl(), anchor.genTime(), other);

        assertThat(TimestampAuthority.verify(swapped, tsa.caFile())).isNotNull();
    }

    @Test
    void aStampDoesNotVerifyUnderAnUnrelatedCa() {
        TsaAnchor anchor = new TimestampAuthority(tsa.url(), tsa.caFile()).stamp(statement);

        assertThat(TimestampAuthority.verify(anchor, LocalTsa.unrelatedCa(dir))).isNotNull();
    }

    @Test
    void aTsaTheCaDoesNotVouchForIsRefusedAtStampTime() {
        TimestampAuthority impostor = new TimestampAuthority(tsa.url(), LocalTsa.unrelatedCa(dir));

        assertThatThrownBy(() -> impostor.stamp(statement))
                .isInstanceOf(TsaException.class)
                .hasMessageContaining("does not verify");
    }

    @Test
    void httpFailuresAndUnreachableTsasAreReportedNotHidden() {
        tsa.failWith(503);
        try {
            assertThatThrownBy(() -> new TimestampAuthority(tsa.url(), tsa.caFile()).stamp(statement))
                    .isInstanceOf(TsaException.class)
                    .hasMessageContaining("503");
        } finally {
            tsa.failWith(0);
        }
        assertThatThrownBy(() ->
                        new TimestampAuthority(URI.create("http://127.0.0.1:9/tsa"), tsa.caFile()).stamp(statement))
                .isInstanceOf(TsaException.class)
                .hasMessageContaining("cannot reach");
    }
}
