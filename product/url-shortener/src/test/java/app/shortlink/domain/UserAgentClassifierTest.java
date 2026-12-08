package app.shortlink.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class UserAgentClassifierTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_2) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.2 Safari/605.1.15",
                "Mozilla/5.0 (X11; Linux x86_64; rv:121.0) Gecko/20100101 Firefox/121.0",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36 Edg/120.0",
                "Mozilla/5.0 (iPhone; CPU iPhone OS 17_2 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148",
                "Opera/9.80 (Windows NT 6.1) Presto/2.12.388 Version/12.16"
            })
    void commonBrowsersAreBrowser(String ua) {
        assertThat(UserAgentClassifier.classify(ua)).isEqualTo(UserAgentClass.BROWSER);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)",
                "Mozilla/5.0 (compatible; bingbot/2.0; +http://www.bing.com/bingbot.htm)",
                "Mozilla/5.0 (compatible; Yahoo! Slurp; http://help.yahoo.com/help/us/ysearch/slurp)",
                "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)",
                "Twitterbot/1.0",
                "Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; GPTBot/1.0)",
                "Baiduspider+(+http://www.baidu.com/search/spider.htm)",
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) HeadlessChrome/120.0 Safari/537.36",
                "SomeCrawler/3.0"
            })
    void crawlersAreBot(String ua) {
        assertThat(UserAgentClassifier.classify(ua)).isEqualTo(UserAgentClass.BOT);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "Zzyzx/1.0", "curl/8.4.0", "Apache-HttpClient/5.2 (Java/21)", "Mozilla/5.0"})
    void anythingElseIsOther(String ua) {
        assertThat(UserAgentClassifier.classify(ua)).isEqualTo(UserAgentClass.OTHER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GOOGLEBOT/2.1", "mozilla/5.0 (x11; linux) gecko/20100101 firefox/121.0"})
    void matchingIgnoresCase(String ua) {
        assertThat(UserAgentClassifier.classify(ua)).isNotEqualTo(UserAgentClass.OTHER);
    }

    @ParameterizedTest
    @ValueSource(strings = {"browser", "bot", "other"})
    void classValuesRoundTrip(String value) {
        assertThat(UserAgentClass.fromValue(value).value()).isEqualTo(value);
    }

    @Test
    void matchingIgnoresCaseAndKeepsTheClass() {
        assertThat(UserAgentClassifier.classify("GOOGLEBOT/2.1")).isEqualTo(UserAgentClass.BOT);
        assertThat(UserAgentClassifier.classify("MOZILLA/5.0 (X11; LINUX) GECKO/20100101 FIREFOX/121.0"))
                .isEqualTo(UserAgentClass.BROWSER);
        assertThat(UserAgentClassifier.classify("OPERA/9.80 (Windows NT 6.1) Presto/2.12"))
                .isEqualTo(UserAgentClass.BROWSER);
    }

    /** Browser tokens count only in a Mozilla- or Opera-style UA. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "curl/8.4.0 Chrome/120.0",
                "MyApp/1.0 (like Gecko/20100101 Firefox/121.0)",
                "okhttp/4.12 Safari/537.36",
                "Java/21 AppleWebKit/537.36 Edg/120.0"
            })
    void browserTokensWithoutAMozillaOrOperaPrefixAreOther(String ua) {
        assertThat(UserAgentClassifier.classify(ua)).isEqualTo(UserAgentClass.OTHER);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Mozilla/5.0 Chromium/120.0",
                "Mozilla/5.0 Firefox/121.0",
                "Mozilla/5.0 Safari/605.1",
                "Mozilla/5.0 Edg/120.0",
                "Mozilla/5.0 Edge/18.19041",
                "Mozilla/5.0 OPR/105.0",
                "Mozilla/5.0 Opera 12",
                "Mozilla/5.0 (compatible; MSIE 9.0; Windows NT 6.1)",
                "Mozilla/5.0 (Windows NT 10.0; Trident/7.0; rv:11.0)",
                "Mozilla/5.0 Gecko/20100101",
                "Mozilla/5.0 AppleWebKit/537.36",
                "Opera/9.80 Presto/2.12"
            })
    void eachBrowserTokenInAMozillaOrOperaUaIsBrowser(String ua) {
        assertThat(UserAgentClassifier.classify(ua)).isEqualTo(UserAgentClass.BROWSER);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Mozilla/5.0 (compatible; Mediapartners-Google/2.1)",
                "Mozilla/5.0 (compatible; Embedly/0.2)",
                "Mozilla/5.0 (X11) Chrome/120.0 Lighthouse",
                "Mozilla/5.0 (compatible; archive.org_archiver)",
                "Mozilla/5.0 (compatible; MJ12crawler) Chrome/120.0",
                "Mozilla/5.0 Firefox/121.0 spider"
            })
    void botTokensWinOverBrowserTokens(String ua) {
        assertThat(UserAgentClassifier.classify(ua)).isEqualTo(UserAgentClass.BOT);
    }

    @Test
    void classValuesAreLowerCaseNames() {
        assertThat(UserAgentClass.BROWSER.value()).isEqualTo("browser");
        assertThat(UserAgentClass.BOT.value()).isEqualTo("bot");
        assertThat(UserAgentClass.OTHER.value()).isEqualTo("other");
        assertThat(UserAgentClass.fromValue("bot")).isEqualTo(UserAgentClass.BOT);
        assertThat(UserAgentClass.fromValue("other")).isEqualTo(UserAgentClass.OTHER);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"BOT", "Browser", "unknown", " bot"})
    void unknownClassValueIsRefused(String value) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> UserAgentClass.fromValue(value))
                .withMessage("unknown user-agent class");
    }
}
