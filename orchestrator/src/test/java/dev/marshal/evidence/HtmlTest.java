package dev.marshal.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HtmlTest {

    @Test
    void escapesMarkupQuotesAndControlCharacters() {
        assertThat(Html.escape("<script>alert('x')</script> & \"q\"\u0007"))
                .isEqualTo("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; &quot;q&quot;\uFFFD");
    }

    @Test
    void makesBidiOverridesAndZeroWidthCharactersVisible() {
        assertThat(Html.escape("ok\u202Eevil\u200B")).isEqualTo("ok[U+202E]evil[U+200B]");
    }

    @Test
    void attributeValuesAreEscaped() {
        assertThat(new Html().el("td", "<b>", "title", "\"><img src=x>").toString())
                .isEqualTo("<td title=\"&quot;&gt;&lt;img src=x&gt;\">&lt;b&gt;</td>");
    }
}
