package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ReferrerHostTest {

    @ParameterizedTest
    @CsvSource({
        "https://news.example.com/a?b=c, news.example.com",
        "https://News.Example.COM/, news.example.com",
        "http://example.org, example.org",
        "https://user:secret@example.org:8443/p?q=1#frag, example.org",
        "https://example.org./x, example.org",
        "https://192.0.2.10/path?x=y, 192.0.2.10",
        "https://[2001:db8::1]:8080/x, [2001:db8::1]",
        "https://my_host.example.com/x?y=z, my_host.example.com",
        "android-app://com.google.android.gm/, com.google.android.gm",
        "'  https://padded.example.com/x  ', padded.example.com",
        "https://pipe.example.com/a?ids=1|2, pipe.example.com",
        "https://space.example.com/a b?c={d}#e^f, space.example.com",
        "https://q.example.com?x=1|2, q.example.com"
    })
    void keepsOnlyTheLowerCaseHost(String referer, String host) {
        assertThat(ReferrerHost.of(referer)).isEqualTo(host);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                "   ",
                "news.example.com/a",
                "/relative/path?x=1",
                "not a url",
                "https://exa mple.com/",
                "mailto:someone@example.com",
                "https:///nohost?x=1",
                "https://%zz/"
            })
    void absentOrUnparseableIsNull(String referer) {
        assertThat(ReferrerHost.of(referer)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://a.example/p?secret=1", "https://a.example/?q=x#y", "https://a.example/x/y/z"})
    void resultNeverHoldsPathOrQuery(String referer) {
        assertThat(ReferrerHost.of(referer)).isEqualTo("a.example").doesNotContain("?", "/", "#");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "://x",
                "://example.com/",
                "  ://example.com/a  ",
                "https:/example.com/x",
                "https:example.com",
                "https://./",
                "https://:8080/",
                "https://user@:8080/",
                "https://a..b/"
            })
    void missingSchemeOrHostIsNull(String referer) {
        assertThat(ReferrerHost.of(referer)).isNull();
    }

    @Test
    void hostOf253CharactersIsKept() {
        String host = host(253);
        assertThat(ReferrerHost.of("https://" + host + "/p")).isEqualTo(host).hasSize(253);
        assertThat(ReferrerHost.of("https://" + host.toUpperCase(Locale.ROOT) + ":8443"))
                .isEqualTo(host);
    }

    @Test
    void hostOf254CharactersIsNull() {
        assertThat(ReferrerHost.of("https://" + host(254) + "/p")).isNull();
    }

    @Test
    void trailingDotIsDroppedBeforeTheLengthCheck() {
        String host = host(253);
        assertThat(ReferrerHost.of("https://" + host + "./p")).isEqualTo(host);
        assertThat(ReferrerHost.of("https://" + host(254) + "./p")).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "https://Example.ORG./, example.org",
        "https://my_host.example.com./x, my_host.example.com",
        "https://user@my_host.example.com/x, my_host.example.com",
        "https://user:pw@My_Host.Example.com:8443/x?q=1, my_host.example.com",
        "https://a@b@my_host.example.com/, my_host.example.com",
        "https://user:pw@example.org/, example.org"
    })
    void dropsUserinfoPortAndTrailingDot(String referer, String host) {
        assertThat(ReferrerHost.of(referer)).isEqualTo(host);
    }

    @ParameterizedTest
    @CsvSource({
        "https://[2001:DB8::1]/x, [2001:db8::1]",
        "http://[::1]:80, [::1]",
        "https://user@[::1]:8443/x, [::1]",
        "https://[::ffff:192.0.2.1]/, [::ffff:192.0.2.1]"
    })
    void keepsBracketedIpv6Literal(String referer, String host) {
        assertThat(ReferrerHost.of(referer)).isEqualTo(host);
    }

    /** Labels of at most 63 characters joined by dots, exactly {@code length} characters long. */
    private static String host(int length) {
        StringBuilder sb = new StringBuilder();
        char label = 'a';
        while (sb.length() < length) {
            if (!sb.isEmpty()) {
                sb.append('.');
            }
            int size = Math.min(63, length - sb.length());
            sb.append(String.valueOf(label).repeat(size));
            label++;
        }
        return sb.toString();
    }
}
