package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class UrlPolicyTest {

    private final UrlPolicy policy =
            new UrlPolicy("localhost", List.of("bit.ly", "tinyurl.com", "t.co", "goo.gl", "ow.ly"));

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://localhost/x",
                "http://localhost:8080/x",
                "http://sub.localhost/x",
                "http://LOCALHOST/x",
                "https://bit.ly/x",
                "https://tinyurl.com/x",
                "https://t.co/x",
                "https://goo.gl/x",
                "https://ow.ly/x",
                "https://www.bit.ly/x",
                "https://a.b.bit.ly/x",
                "https://BIT.LY/x",
                "https://Www.Bit.Ly:443/x",
                "https://bit.ly./x"
            })
    void refusesOwnHostAndBlockedHostsWithSubdomains(String url) {
        assertThatThrownBy(() -> policy.normalize(url))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("not allowed");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://notbit.ly/x",
                "https://bit.ly.example.com/x",
                "https://mylocalhost/x",
                "https://localhost.example/x",
                "https://at.co/x",
                "https://example.com/bit.ly"
            })
    void allowsHostsThatOnlyResembleRefusedOnes(String url) {
        assertThat(policy.normalize(url)).isEqualTo(url);
    }

    @Test
    void refusesConfiguredPublicHostAndItsSubdomains() {
        UrlPolicy custom = new UrlPolicy("Sho.rt", List.of());

        assertThatThrownBy(() -> custom.normalize("https://sho.rt/abc")).isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> custom.normalize("https://www.SHO.RT/abc")).isInstanceOf(InvalidInputException.class);
        assertThat(custom.normalize("http://localhost/x")).isEqualTo("http://localhost/x");
        assertThat(custom.normalize("https://bit.ly/x")).isEqualTo("https://bit.ly/x");
    }

    @Test
    void refusesIdnFormOfAPunycodeConfiguredHost() {
        UrlPolicy custom = new UrlPolicy("bücher.example", null);

        assertThatThrownBy(() -> custom.normalize("https://xn--bcher-kva.example/x"))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> custom.normalize("https://www.bücher.example/x"))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void withoutRefusedHostsAllowsLocalhost() {
        assertThat(new UrlPolicy(null, null).normalize("http://localhost/x")).isEqualTo("http://localhost/x");
    }

    @Test
    void keepsPlainHttpsUrlUnchanged() {
        assertThat(policy.normalize("https://example.com/a?b=c#d")).isEqualTo("https://example.com/a?b=c#d");
    }

    @Test
    void acceptsHttpWithPort() {
        assertThat(policy.normalize("http://example.com:8080/x")).isEqualTo("http://example.com:8080/x");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://example.com:0/x",
                "https://example.com:65536/x",
                "https://example.com:99999999/x",
                "https://example.com:99999999999999999999999/x",
                "http://[2001:db8::1]:70000/x"
            })
    void refusesPortOutsideRange(String url) {
        assertThatThrownBy(() -> policy.normalize(url))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("port");
    }

    @Test
    void acceptsBoundaryPorts() {
        assertThat(policy.normalize("https://example.com:1/x")).isEqualTo("https://example.com:1/x");
        assertThat(policy.normalize("https://example.com:65535/x")).isEqualTo("https://example.com:65535/x");
        assertThat(policy.normalize("https://example.com:00080/x")).isEqualTo("https://example.com:00080/x");
    }

    @Test
    void acceptsUrlWithoutPath() {
        assertThat(policy.normalize("https://example.com")).isEqualTo("https://example.com");
    }

    @Test
    void lowerCasesSchemeAndHost() {
        assertThat(policy.normalize("HTTPS://Example.COM/Path")).isEqualTo("https://example.com/Path");
    }

    @Test
    void convertsIdnHostToPunycode() {
        assertThat(policy.normalize("https://bücher.example/x")).isEqualTo("https://xn--bcher-kva.example/x");
    }

    @Test
    void convertsIdnHostWithPort() {
        assertThat(policy.normalize("https://bücher.example:8443/x")).isEqualTo("https://xn--bcher-kva.example:8443/x");
    }

    @Test
    void keepsIpv6Literal() {
        assertThat(policy.normalize("http://[2001:DB8::1]:8080/x")).isEqualTo("http://[2001:db8::1]:8080/x");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void refusesMissingUrl(String url) {
        assertThatThrownBy(() -> policy.normalize(url))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("required");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ftp://example.com/x",
                "javascript:alert(1)",
                "/path",
                "example.com/path",
                "mailto:someone@example.com",
                "http://",
                "https:///path",
                "https://exa mple.com/",
                "http:example.com",
                "https://example.com:80a/"
            })
    void refusesNonAbsoluteHttpUrls(String url) {
        assertThatThrownBy(() -> policy.normalize(url)).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void acceptsExactly2048Characters() {
        String url = "https://example.com/" + "a".repeat(2048 - "https://example.com/".length());
        assertThat(policy.normalize(url)).isEqualTo(url);
    }

    @Test
    void refuses2049Characters() {
        String url = "https://example.com/" + "a".repeat(2049 - "https://example.com/".length());
        assertThatThrownBy(() -> policy.normalize(url))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("2048");
    }

    @Test
    void refusesUrlThatExceedsTheLimitOnlyAfterPunycode() {
        String prefix = "https://bücher.example/";
        String url = prefix + "a".repeat(2048 - prefix.length());
        assertThat(url).hasSize(2048);
        assertThatThrownBy(() -> policy.normalize(url)).isInstanceOf(InvalidInputException.class);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://user:pass@example.com/",
                "https://user@example.com/",
                "https://@example.com/",
                "https://user@bücher.example/"
            })
    void refusesUserinfo(String url) {
        assertThatThrownBy(() -> policy.normalize(url))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("userinfo");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://bit.ly／.example.com/x",
                "https://user＠evil.example/x",
                "https://example.com：8080/x",
                "https://%62it.ly/x",
                "http://%6Cocalhost/x",
                "https://exa%20mple.com/x",
                "http://[2001:db8::1%25eth0]/x"
            })
    void refusesHostsThatAreNotPlainAfterConversion(String url) {
        assertThatThrownBy(() -> policy.normalize(url)).isInstanceOf(InvalidInputException.class);
    }

    /** IDNA deviation characters: IDNA2003 (java.net.IDN) maps them, browsers encode them -> refuse. */
    @ParameterizedTest
    @ValueSource(ints = {0x00DF, 0x1E9E, 0x03C2, 0x200C, 0x200D})
    void refusesHostsWithIdnaDeviationCharacters(int codePoint) {
        String c = Character.toString(codePoint);
        assertThatThrownBy(() -> policy.normalize("https://fa" + c + ".de/x"))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> policy.normalize("https://sub.a" + c + "b.example:8443/x"))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void deviationCharactersOutsideTheHostAreStillAllowed() {
        String sharpS = Character.toString(0x00DF);
        String finalSigma = Character.toString(0x03C2);
        assertThat(policy.normalize("https://example.com/fa" + sharpS + "?q=" + finalSigma))
                .isEqualTo("https://example.com/fa%C3%9F?q=%CF%82");
    }

    @Test
    void percentEncodesNonAsciiPathQueryAndFragment() {
        assertThat(policy.normalize("https://example.com/日本?q=é#😀"))
                .isEqualTo("https://example.com/%E6%97%A5%E6%9C%AC?q=%C3%A9#%F0%9F%98%80");
        assertThat(policy.normalize("https://example.com/%E6%97%A5")).isEqualTo("https://example.com/%E6%97%A5");
    }

    @Test
    void appliesTheLengthLimitAfterPercentEncoding() {
        String prefix = "https://example.com/";
        String url = prefix + "é".repeat(2048 - prefix.length());
        assertThatThrownBy(() -> policy.normalize(url))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("2048");
    }

    @Test
    void errorMessagesDoNotEchoTheUrl() {
        assertThatThrownBy(() -> policy.normalize("ftp://secret.example/token"))
                .isInstanceOf(InvalidInputException.class)
                .message()
                .doesNotContain("secret");
    }

    // ---------------------------------------------------------------- isValidPort: digits only, 1-65535

    @ParameterizedTest
    @ValueSource(
            strings = {"1", "9", "10", "80", "99", "8089", "65535", "000001", "00080", "0065535", "0000000009", "19999"
            })
    void isValidPortAcceptsOneTo65535WithOrWithoutLeadingZeros(String port) {
        assertThat(UrlPolicy.isValidPort(port)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "0",
                "00",
                "00000",
                "000000",
                "65536",
                "0065536",
                "99999",
                "100000",
                "999999",
                "123456",
                "99999999999999999999999",
                "-1",
                "+1",
                "1a",
                "a1",
                " 1",
                "/",
                ":",
                "8/",
                "8:"
            })
    void isValidPortRefusesZeroOutOfRangeAndNonDigits(String port) {
        assertThat(UrlPolicy.isValidPort(port)).isFalse();
    }

    @Test
    void portWithOnlyZerosIsRefusedWithThePortMessage() {
        assertThatThrownBy(() -> policy.normalize("https://example.com:00000/x"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("url has an invalid port (must be 1-65535)");
    }

    @Test
    void portNineAndLeadingZeroPortsAreKeptAsSubmitted() {
        assertThat(policy.normalize("https://example.com:9/x")).isEqualTo("https://example.com:9/x");
        assertThat(policy.normalize("https://example.com:000001/x")).isEqualTo("https://example.com:000001/x");
    }

    @Test
    void emptyPortIsDroppedFromTheNormalizedUrl() {
        // RFC 3986 6.2.3: an empty port is the default port; the ':' delimiter is omitted.
        assertThat(policy.normalize("http://example.com:/x")).isEqualTo("http://example.com/x");
    }

    // ---------------------------------------------------------------- IPv6 literals

    @Test
    void keepsIpv6LiteralWithoutPort() {
        assertThat(policy.normalize("http://[2001:DB8::1]/x")).isEqualTo("http://[2001:db8::1]/x");
        assertThat(policy.normalize("https://[::1]")).isEqualTo("https://[::1]");
    }

    @Test
    void ipv6PortBoundaries() {
        assertThat(policy.normalize("http://[::1]:1/x")).isEqualTo("http://[::1]:1/x");
        assertThat(policy.normalize("http://[::1]:65535/x")).isEqualTo("http://[::1]:65535/x");
        assertThatThrownBy(() -> policy.normalize("http://[::1]:0/x"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("url has an invalid port (must be 1-65535)");
    }

    // ---------------------------------------------------------------- host presence and userinfo

    @Test
    void portWithoutHostIsRefusedAsMissingHost() {
        assertThatThrownBy(() -> policy.normalize("http://:8080/x"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("url must have a host");
    }

    @Test
    void emptyUserinfoBeforeANonAsciiHostIsRefusedAsUserinfo() {
        assertThatThrownBy(() -> policy.normalize("https://@bücher.example/x"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("url must not contain userinfo");
        assertThatThrownBy(() -> policy.normalize("https://@example.com/x"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("url must not contain userinfo");
    }

    // ---------------------------------------------------------------- trailing dot / canonical host

    @Test
    void trailingDotOfAnAllowedHostIsKept() {
        assertThat(policy.normalize("https://example.com./x")).isEqualTo("https://example.com./x");
        assertThat(policy.normalize("https://Example.COM.:8443/x")).isEqualTo("https://example.com.:8443/x");
    }

    @Test
    void refusedHostConfiguredWithTrailingDotMatchesWithAndWithoutDot() {
        UrlPolicy custom = new UrlPolicy("Sho.Rt.", List.of("Bit.Ly."));

        for (String url : List.of(
                "https://sho.rt/x",
                "https://sho.rt./x",
                "https://www.sho.rt/x",
                "https://www.sho.rt./x",
                "https://bit.ly/x",
                "https://a.bit.ly./x")) {
            assertThatThrownBy(() -> custom.normalize(url))
                    .as(url)
                    .isInstanceOf(InvalidInputException.class)
                    .hasMessage("url host is not allowed (own host or a known url shortener)");
        }
        assertThat(custom.normalize("https://notsho.rt/x")).isEqualTo("https://notsho.rt/x");
        assertThat(custom.normalize("https://sho.rt.example/x")).isEqualTo("https://sho.rt.example/x");
    }

    @Test
    void refusedHostIsMatchedOnLabelBoundariesOnly() {
        UrlPolicy custom = new UrlPolicy(null, List.of("t.co"));

        assertThat(custom.normalize("https://at.co/x")).isEqualTo("https://at.co/x");
        assertThat(custom.normalize("https://t.com/x")).isEqualTo("https://t.com/x");
        assertThat(custom.normalize("https://t.co.uk/x")).isEqualTo("https://t.co.uk/x");
        assertThat(custom.normalize("https://xt.co/x")).isEqualTo("https://xt.co/x");
        assertThatThrownBy(() -> custom.normalize("https://x.t.co/x"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("url host is not allowed (own host or a known url shortener)");
        assertThatThrownBy(() -> custom.normalize("https://T.CO:8443/x"))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage("url host is not allowed (own host or a known url shortener)");
    }

    @Test
    void blankPublicHostAndBlankBlockedHostsMeanNone() {
        UrlPolicy custom = new UrlPolicy("   ", List.of("", " "));

        assertThat(custom.normalize("http://localhost/x")).isEqualTo("http://localhost/x");
        assertThat(custom.normalize("https://bit.ly/x")).isEqualTo("https://bit.ly/x");
    }

    @Test
    void invalidRefusedHostInConfigurationIsRejected() {
        assertThatThrownBy(() -> new UrlPolicy("bad/host", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("invalid refused host in configuration")
                .hasCauseInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> new UrlPolicy(null, List.of("ok.example", "faß.de")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("invalid refused host in configuration");
    }

    // ---------------------------------------------------------------- encodeNonAscii

    @Test
    void encodeNonAsciiKeepsAsciiAndEncodesFrom0x80() {
        assertThat(UrlPolicy.encodeNonAscii("a\u007Fz")).isEqualTo("a\u007Fz");
        assertThat(UrlPolicy.encodeNonAscii("\u0080")).isEqualTo("%C2%80");
        assertThat(UrlPolicy.encodeNonAscii("xÿy")).isEqualTo("x%C3%BFy");
        assertThat(UrlPolicy.encodeNonAscii("߿ࠀ")).isEqualTo("%DF%BF%E0%A0%80");
        assertThat(UrlPolicy.encodeNonAscii("")).isEmpty();
    }
}
