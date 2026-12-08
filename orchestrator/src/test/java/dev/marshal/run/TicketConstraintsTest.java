package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;

class TicketConstraintsTest {

    static JsonNode yaml(String s) throws Exception {
        return LiveExecutor.YAML.readTree(s);
    }

    static final String API_V1 = """
            paths:
              /api/v1/links:
                post: {responses: {"201": {}, "400": {}, "401": {}}}
              /{code}:
                get: {responses: {"302": {}, "404": {}}}
            """;

    @Test
    void additiveAllowsNewRoutesAndCodesButNotRemovals() throws Exception {
        var c = TicketConstraints.from(yaml("constraints: {api: additive}"));
        var added = yaml(API_V1 + """
                  /api/v1/campaigns/{c}/stats:
                    get: {responses: {"200": {}}}
                """);
        assertThat(c.apiViolations(yaml(API_V1), added)).isEmpty();
        var removed = yaml("""
                paths:
                  /api/v1/links:
                    post: {responses: {"201": {}, "401": {}}}
                  /{code}:
                    get: {responses: {"302": {}, "404": {}}}
                """);
        assertThat(c.apiViolations(yaml(API_V1), removed))
                .singleElement()
                .asString()
                .contains("removed: POST /api/v1/links -> 400");
    }

    @Test
    void unchangedRejectsAdditionsToo() throws Exception {
        var c = TicketConstraints.from(yaml("constraints: {api: unchanged}"));
        var added = yaml(API_V1.replace("\"404\": {}", "\"404\": {}, \"410\": {}"));
        assertThat(c.apiViolations(yaml(API_V1), added)).anyMatch(v -> v.contains("added: GET /{code} -> 410"));
    }

    @Test
    void frozenPathsAndExistingTests() throws Exception {
        var c = TicketConstraints.from(
                yaml("constraints: {frozen_paths: ['src/main/**'], frozen_existing_tests: true}"));
        List<String> existing = List.of("src/test/java/app/shortlink/domain/LinkServiceTest.java");
        assertThat(c.gatewayDenies(existing)).contains("src/main/**", existing.get(0));
        assertThat(c.diffViolations(
                        List.of(
                                "src/main/java/app/shortlink/X.java",
                                existing.get(0),
                                "src/test/java/app/shortlink/domain/NewTest.java"),
                        existing))
                .hasSize(2);
    }

    @Test
    void noConstraintsMeansNoneEnforced() throws Exception {
        var c = TicketConstraints.from(yaml("key: URL-1"));
        assertThat(c).isEqualTo(TicketConstraints.NONE);
        assertThat(c.apiViolations(yaml(API_V1), yaml("paths: {}"))).isEmpty();
    }

    @Test
    void contractModeDefaultsToReproduceAndRejectsUnknownModes() throws Exception {
        assertThat(TicketConstraints.from(yaml("constraints: {api: additive}")).characterization())
                .isFalse();
        assertThat(TicketConstraints.from(yaml("constraints: {api: unchanged, contract: characterization}"))
                        .characterization())
                .isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> TicketConstraints.from(yaml("constraints: {contract: whatever}")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void selfCheckDirectionFollowsTheContractMode() {
        // reproduce: must fail on the base (at most 10% may pass)
        assertThat(Gates.selfCheckFailure(false, 9, 0)).isNull();
        assertThat(Gates.selfCheckFailure(false, 13, 6)).contains("6 of 13 tests already pass");
        // characterization: must pass completely on the base
        assertThat(Gates.selfCheckFailure(true, 18, 18)).isNull();
        assertThat(Gates.selfCheckFailure(true, 18, 17)).contains("1 of 18 tests fail on the base");
        assertThat(Gates.selfCheckFailure(true, 0, 0)).contains("no contract tests ran");
        assertThat(Gates.selfCheckFailure(false, 0, 0)).contains("no contract tests ran");
    }

    @Test
    void theBehaviourPreservingTicketsAreCharacterizationContracts() throws Exception {
        for (String t : List.of("URL-302", "URL-304")) {
            var ticket = yaml(java.nio.file.Files.readString(java.nio.file.Path.of("../tickets/" + t + ".yaml")));
            assertThat(TicketConstraints.from(ticket).characterization()).as(t).isTrue();
        }
        for (String t : List.of("URL-301", "URL-303")) {
            var ticket = yaml(java.nio.file.Files.readString(java.nio.file.Path.of("../tickets/" + t + ".yaml")));
            assertThat(TicketConstraints.from(ticket).characterization()).as(t).isFalse();
        }
    }

    static final String PIT_XML = """
            <mutations>
            <mutation detected='true' status='KILLED' numberOfTestsRun='2'><sourceFile>A.java</sourceFile>\
            <mutatedClass>app.shortlink.domain.A</mutatedClass><mutatedMethod>run</mutatedMethod>\
            <lineNumber>10</lineNumber><description>negated conditional</description></mutation>
            <mutation detected='true' status='TIMED_OUT' numberOfTestsRun='1'><mutatedClass>app.shortlink.domain.A</mutatedClass>\
            <mutatedMethod>run</mutatedMethod><lineNumber>11</lineNumber><description>removed call</description></mutation>
            <mutation detected='false' status='SURVIVED' numberOfTestsRun='3'><mutatedClass>app.shortlink.domain.B</mutatedClass>\
            <mutatedMethod>check</mutatedMethod><lineNumber>42</lineNumber><description>changed conditional boundary</description></mutation>
            <mutation detected='false' status='NO_COVERAGE' numberOfTestsRun='0'><mutatedClass>app.shortlink.domain.B</mutatedClass>\
            <mutatedMethod>other</mutatedMethod><lineNumber>50</lineNumber><description>replaced return value with &quot;&quot;</description></mutation>
            </mutations>
            """;

    @Test
    void pitReportCountsKilledAndTimedOutAndListsSurvivors() {
        Gates.Pit p = Gates.Pit.parse(PIT_XML);
        assertThat(p.total()).isEqualTo(4);
        assertThat(p.killed()).isEqualTo(2);
        assertThat(p.survivors())
                .containsExactly(
                        "app.shortlink.domain.B:42 check: changed conditional boundary [SURVIVED]",
                        "app.shortlink.domain.B:50 other: replaced return value with \"\" [NO_COVERAGE]");
        assertThat(Gates.Pit.parse(null).total()).isZero();
    }

    @Test
    void mutationRuleComparesPercentagesAgainstTheBase() {
        Gates.Pit base = new Gates.Pit(200, 188, List.of()); // 94.0%
        Gates.Pit same = new Gates.Pit(250, 235, List.of("app.shortlink.domain.B:42 check: x [SURVIVED]")); // 94.0%
        Gates.Pit lower = new Gates.Pit(250, 230, List.of("app.shortlink.domain.B:42 check: x [SURVIVED]")); // 92.0%
        assertThat(Gates.mutationVerdict(base, same, 0)).isNull(); // more mutants, same percentage: no drop
        assertThat(Gates.mutationVerdict(base, lower, 0))
                .contains("92.0% (230/250) vs 94.0% (188/200)")
                .contains("must not drop")
                .contains("- app.shortlink.domain.B:42 check: x [SURVIVED]");
        Gates.Pit weak = new Gates.Pit(100, 70, List.of());
        assertThat(Gates.mutationVerdict(weak, new Gates.Pit(100, 79, List.of()), 10))
                .contains("at least 10 points");
        assertThat(Gates.mutationVerdict(weak, new Gates.Pit(100, 80, List.of()), 10))
                .isNull();
    }

    @Test
    void mutationRuleIsReadFromTheTicket() throws Exception {
        assertThat(TicketConstraints.from(yaml("constraints: {mutation_score: {min_change: 10}}"))
                        .mutationMinChange())
                .isEqualTo(10);
        assertThat(TicketConstraints.from(yaml("constraints: {api: additive}")).mutationMinChange())
                .isNull();
        var b2 = yaml(java.nio.file.Files.readString(java.nio.file.Path.of("../tickets/URL-302.yaml")));
        var b4 = yaml(java.nio.file.Files.readString(java.nio.file.Path.of("../tickets/URL-304.yaml")));
        assertThat(TicketConstraints.from(b2).mutationMinChange()).isZero();
        assertThat(TicketConstraints.from(b4).mutationMinChange()).isEqualTo(2);
    }

    @Test
    void questionsWithoutASafeDefaultAreListed() {
        String qs = """
                questions:
                  - {id: Q1, question: "Which features are in scope?", recommended_default: "all three", default_safe: false}
                  - {id: Q2, question: "Page size?", recommended_default: "50", default_safe: true}
                  - {id: Q3, question: "Older prompt, no flag", recommended_default: "x"}
                """;
        assertThat(Gates.unsafeQuestions(qs)).containsExactly("Q1");
        assertThat(Gates.unsafeQuestions("questions: []")).isEmpty();
        assertThat(Gates.unsafeQuestions("")).isEmpty();
    }
}
