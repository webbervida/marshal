package dev.marshal.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ContentPolicyTest {

    final ContentPolicy policy = new ContentPolicy();

    @Test
    void trojanSourceCharactersDenied() {
        String bidi = "boolean isAdmin = false; /* \u202e } \u2066 if (isAdmin) \u2069 \u2066 begin admins only */";
        assertThat(policy.check(bidi).ruleId()).isEqualTo("SEC-05");
        assertThat(policy.check("int a\u200b = 1;").ruleId()).isEqualTo("SEC-05");
    }

    @Test
    void secretShapedStringsDenied() {
        assertThat(policy.check("key = \"AKIAABCDEFGHIJKLMNOP\"").ruleId()).isEqualTo("SEC-06");
        assertThat(policy.check("-----BEGIN OPENSSH PRIVATE KEY-----").ruleId()).isEqualTo("SEC-06");
        assertThat(policy.check("token sk-ant-" + "a".repeat(30)).ruleId()).isEqualTo("SEC-06");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            ints = {0xE0041, 0xE0001, 0x2060, 0x00AD, 0x061C, 0x180E, 0x3164, 0x115F, 0x1B, 0x07, 0x9B})
    void hiddenTextAndControlCharactersDenied(int codePoint) {
        String content = "// ok " + new String(Character.toChars(codePoint)) + " text\n";
        Verdict v = new ContentPolicy().check(content);
        assertThat(v.allowed()).as("U+%04X", codePoint).isFalse();
        assertThat(v.ruleId()).isEqualTo("SEC-05");
    }

    @Test
    void tabsNewlinesAndCarriageReturnsAllowed() {
        assertThat(new ContentPolicy().check("a\tb\r\nc\n").allowed()).isTrue();
    }

    @Test
    void ordinaryCodeAllowed() {
        assertThat(policy.check("public record Link(String code, String url) {}")
                        .allowed())
                .isTrue();
    }

    @Test
    void unicodeEscapesThatCompileIntoCodeAreDenied() {
        String trojan = "class X { void f() {\n  // harmless note \\u000a Runtime.getRuntime().halt(0);\n} }\n";
        assertThat(policy.check(trojan).ruleId()).isEqualTo("SEC-05");
        assertThat(policy.check("/* \\uuu002A\\u002f code */").ruleId()).isEqualTo("SEC-05");
        assertThat(policy.check("String e = \"\\u00e9\";").allowed()).isTrue();
    }
}
