package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class VisitorHasherTest {

    private static final String SALT_DAY_1 = "a".repeat(64);
    private static final String SALT_DAY_2 = "b".repeat(64);

    @Test
    void isHexSha256OfIpFollowedBySalt() throws Exception {
        String expected = HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(("203.0.113.5" + SALT_DAY_1).getBytes(StandardCharsets.UTF_8)));

        assertThat(VisitorHasher.hash("203.0.113.5", SALT_DAY_1))
                .isEqualTo(expected)
                .hasSize(64);
    }

    @Test
    void sameIpSameDaySaltGivesSameHash() {
        assertThat(VisitorHasher.hash("203.0.113.5", SALT_DAY_1))
                .isEqualTo(VisitorHasher.hash("203.0.113.5", SALT_DAY_1));
    }

    @Test
    void differentDaySaltGivesDifferentHash() {
        assertThat(VisitorHasher.hash("203.0.113.5", SALT_DAY_1))
                .isNotEqualTo(VisitorHasher.hash("203.0.113.5", SALT_DAY_2));
    }

    @Test
    void differentIpGivesDifferentHash() {
        assertThat(VisitorHasher.hash("203.0.113.5", SALT_DAY_1))
                .isNotEqualTo(VisitorHasher.hash("203.0.113.6", SALT_DAY_1));
    }

    @Test
    void hashDoesNotContainTheIp() {
        assertThat(VisitorHasher.hash("203.0.113.5", SALT_DAY_1)).doesNotContain("203.0.113.5");
    }

    @Test
    void nullsAreRejected() {
        assertThatThrownBy(() -> VisitorHasher.hash(null, SALT_DAY_1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> VisitorHasher.hash("203.0.113.5", null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void nullGuardsNameTheArgument() {
        assertThatNullPointerException()
                .isThrownBy(() -> VisitorHasher.hash(null, SALT_DAY_1))
                .withMessage("ip");
        assertThatNullPointerException()
                .isThrownBy(() -> VisitorHasher.hash("203.0.113.5", null))
                .withMessage("saltHex");
    }

    @Test
    void knownSha256VectorsOfTheConcatenation() {
        // SHA-256("") and SHA-256("abc") from FIPS 180-2
        assertThat(VisitorHasher.hash("", ""))
                .isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(VisitorHasher.hash("a", "bc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(VisitorHasher.hash("ab", "c")).isEqualTo(VisitorHasher.hash("a", "bc"));
    }

    @Test
    void ipComesBeforeTheSalt() {
        assertThat(VisitorHasher.hash("203.0.113.5", SALT_DAY_1)).isEqualTo(Sha256.hex("203.0.113.5" + SALT_DAY_1));
        assertThat(VisitorHasher.hash("203.0.113.5", SALT_DAY_1)).isNotEqualTo(Sha256.hex(SALT_DAY_1 + "203.0.113.5"));
    }
}
