package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;

import dev.marshal.gateway.FeedbackFormatter;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The defect a live run found: a frozen test whose own code threw (Set.of with equal elements), so nothing could pass it. */
class ContractLintTest {

    static String report(String body) {
        return "<testsuite><testcase classname=\"app.shortlink.contract.StatsTest\" name=\"req035_dates\">" + body
                + "</testcase></testsuite>";
    }

    @Test
    void testCodeThatThrowsIsFlagged() {
        String xml =
                report("<error type=\"java.lang.IllegalArgumentException\" message=\"duplicate element: 2026-12-03\">"
                        + "java.lang.IllegalArgumentException: duplicate element\n\tat java.base/java.util.ImmutableCollections$SetN.&lt;init&gt;"
                        + "\n\tat app.shortlink.contract.StatsTest.req035_dates(StatsTest.java:198)</error>");
        var s = new FeedbackFormatter().surefire(List.of(xml));
        assertThat(Gates.suspectTestDefects(s))
                .singleElement()
                .asString()
                .contains("IllegalArgumentException")
                .contains("StatsTest.java:198");
    }

    @Test
    void ordinaryAssertionFailuresOnTheScaffoldAreFine() {
        String xml = report(
                "<failure type=\"java.lang.AssertionError\" message=\"Expected status code &lt;201&gt; but was &lt;403&gt;\">"
                        + "java.lang.AssertionError\n\tat app.shortlink.contract.StatsTest.req035_dates(StatsTest.java:40)</failure>");
        assertThat(Gates.suspectTestDefects(new FeedbackFormatter().surefire(List.of(xml))))
                .isEmpty();
    }

    @Test
    void surefireNamesWithParametersMatchTheLock() {
        assertThat(Gates.testId("app.shortlink.contract.X#req032_logs(CapturedOutput)"))
                .isEqualTo("app.shortlink.contract.X#req032_logs");
        assertThat(Gates.testId("app.shortlink.contract.X#req009_cases(String)[3]"))
                .isEqualTo("app.shortlink.contract.X#req009_cases");
        assertThat(Gates.testId("app.shortlink.contract.X#plain @ app.shortlink.X.y(X.java:1)"))
                .isEqualTo("app.shortlink.contract.X#plain");
    }
}
