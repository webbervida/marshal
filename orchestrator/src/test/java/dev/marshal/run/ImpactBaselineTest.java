package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ImpactBaselineTest {

    static final Map<String, String> CODE = Map.of(
            "src/main/java/app/shortlink/api/LinkController.java", """
                    package app.shortlink.api;
                    import app.shortlink.domain.LinkService;
                    class LinkController {
                      @PostMapping("/api/v1/links") void create() {}
                      @GetMapping("/{code}") void redirect() {}
                    }""",
            "src/main/java/app/shortlink/domain/LinkService.java", """
                    package app.shortlink.domain;
                    class LinkService { void expiresAt() {} }""",
            "src/main/java/app/shortlink/analytics/StatsService.java", """
                    package app.shortlink.analytics;
                    import app.shortlink.persistence.ClickRepository;
                    class StatsService { void clicksByDay() {} }""",
            "src/main/java/app/shortlink/persistence/ClickRepository.java", """
                    package app.shortlink.persistence;
                    class ClickRepository {}""",
            "src/main/resources/db/migration/V2__links.sql",
                    "CREATE TABLE links (code text); CREATE TABLE IF NOT EXISTS clicks (id bigint);");

    @Test
    void buildsGraphRoutesTablesAndCandidates() {
        var r = ImpactBaseline.analyse(
                CODE, "Campaign analytics: tag links with a campaign and see clicksbyday per campaign");
        assertThat(r.packageGraph()).containsEntry("app.shortlink.api", Set.of("app.shortlink.domain"));
        assertThat(r.routes().get("src/main/java/app/shortlink/api/LinkController.java"))
                .containsExactly("POST /api/v1/links", "GET /{code}");
        assertThat(r.tables()).containsKeys("links", "clicks");
        assertThat(r.candidateFiles()).contains("src/main/java/app/shortlink/analytics/StatsService.java");
    }

    @Test
    void followsOneHopAlongImports() {
        var r = ImpactBaseline.analyse(CODE, "expiresAt handling for expired links");
        assertThat(r.candidateFiles())
                .contains(
                        "src/main/java/app/shortlink/domain/LinkService.java",
                        "src/main/java/app/shortlink/api/LinkController.java"); // controller depends on the domain
        // package
    }

    @Test
    void combinesClassLevelPrefixWithMethodRoutes() {
        var r = ImpactBaseline.analyse(Map.of("src/main/java/app/x/api/C.java", """
                        package app.x.api;
                        @RestController
                        @RequestMapping("/api/v1/links")
                        public class C {
                          @PostMapping void create() {}
                          @GetMapping("/{code}") void get() {}
                        }"""), "nothing");
        assertThat(r.routes().get("src/main/java/app/x/api/C.java")).containsExactly("GET /api/v1/links/{code}");
    }

    @Test
    void ignoresTermsFoundInMostFilesAndRanksRoutesNamedInTheTicket() {
        var code = new java.util.HashMap<String, String>();
        for (int i = 0; i < 20; i++) {
            code.put("src/main/java/app/x/F" + i + ".java", "package app.x; class F" + i + " { String link; }");
        }
        code.put("src/main/java/app/x/R.java", """
                package app.x;
                class R { @GetMapping("/{code}") void follow() { String link; } }""");
        var r = ImpactBaseline.analyse(code, "Steps: GET /{code} for a link answers the wrong status");
        assertThat(r.candidateFiles()).containsExactly("src/main/java/app/x/R.java");
    }

    @Test
    void aClassNamedInTheTicketIsACandidateEvenWhenItsNameIsEverywhere() {
        var code = new java.util.HashMap<String, String>();
        for (int i = 0; i < 20; i++) {
            code.put(
                    "src/main/java/app/x/F" + i + ".java",
                    "package app.x;\nimport app.x.domain.LinkService;\nclass F" + i + " { LinkService s; }");
        }
        code.put("src/main/java/app/x/domain/LinkService.java", "package app.x.domain;\nclass LinkService {}");
        var r = ImpactBaseline.analyse(code, "Split LinkService into focused services. Behaviour must not change.");
        assertThat(r.candidateFiles()).contains("src/main/java/app/x/domain/LinkService.java");
        assertThat(r.candidates().get("src/main/java/app/x/domain/LinkService.java"))
                .contains("class LinkService is named in the ticket");
    }

    @Test
    void scoresPrecisionAndRecall() {
        var s = ImpactBaseline.Score.of(Set.of("a", "b", "c", "d"), Set.of("a", "b", "x"));
        assertThat(s.hits()).isEqualTo(2);
        assertThat(s.precision()).isEqualTo(0.5);
        assertThat(s.recall()).isCloseTo(0.667, org.assertj.core.data.Offset.offset(0.001));
    }
}
