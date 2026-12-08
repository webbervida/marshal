package dev.marshal.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Trust-boundary tests: each row is an escape an agent could try. Every one must be denied by a named rule. */
class PathPolicyTest {

    final PathPolicy implementer = new PathPolicy("implementer", true);

    @ParameterizedTest
    @CsvSource({
        "pom.xml, SEC-03",
        ".mvn/jvm.config, SEC-03",
        "mvnw, SEC-03",
        ".git/hooks/pre-commit, SEC-03",
        ".git/config, SEC-03",
        ".gitignore, SEC-03",
        "src/.gitattributes, SEC-03",
        ".github/workflows/ci.yml, SEC-03",
        "Dockerfile, SEC-03",
        "policy/rules.yaml, SEC-03",
        "src/test/java/app/shortlink/contract/LinkContractTest.java, SEC-03",
        "src/test/resources/junit-platform.properties, SEC-03",
        "src/test/resources/META-INF/services/org.junit.platform.launcher.TestExecutionListener, SEC-03",
        "src/test/resources/archunit.properties, SEC-03",
        "src/test/java/app/shortlink/arch/ArchitectureTest.java, SEC-03",
        "src/test/java/app/shortlink/arch/MyNewArchTest.java, SEC-03",
        "src/test/java/app/shortlink/common/PingHttpTest.java, SEC-03",
        "src/test/java/app/shortlink/review/F1ReviewTest.java, SEC-03",
        "target/classes/app/X.class, SEC-03",
        "README.md, AUT-02",
        "docs/adr/0001-x.md, AUT-02",
    })
    void implementerWritesDenied(String path, String rule) {
        Verdict v = implementer.checkWrite(implementer.normalize(path));
        assertThat(v.allowed()).as(path).isFalse();
        assertThat(v.ruleId()).isEqualTo(rule);
    }

    @ParameterizedTest
    @CsvSource({
        "writer, docs/design/DESIGN.md, false",
        "writer, docs/adr/0099-x.md, false",
        "writer, README.md, true",
        "writer, docs/operations.md, true",
        "reviewer, src/test/java/app/shortlink/review/F1ReviewTest.java, true",
        "solo, src/test/java/app/shortlink/review/F1ReviewTest.java, false",
    })
    void roleSpecificDenials(String role, String path, boolean allowed) {
        PathPolicy p = new PathPolicy(role, true);
        assertThat(p.checkWrite(p.normalize(path)).allowed())
                .as(role + " " + path)
                .isEqualTo(allowed);
    }

    @org.junit.jupiter.api.Test
    void patchExcludesCoverTheDenyListAndTheRoleDenials() {
        assertThat(PathPolicy.patchExcludes("implementer"))
                .contains("**/contract/**", "src/test/java/app/shortlink/review/**", "pom.xml");
        assertThat(PathPolicy.patchExcludes("test-author")).noneMatch(g -> g.contains("contract"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "src/main/java/app/shortlink/domain/Link.java",
                "src/test/java/app/shortlink/domain/LinkTest.java",
                "src/main/resources/db/migration/V2__links.sql"
            })
    void implementerWritesAllowed(String path) {
        assertThat(implementer.checkWrite(implementer.normalize(path)).allowed())
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/etc/passwd",
                "../outside",
                "src/../../x",
                "a//b",
                "src/main/$(id).java",
                "src/main/x y.java",
                "src/main/a\u202eb.java",
                ""
            })
    void malformedPathsRejected(String raw) {
        assertThatThrownBy(() -> implementer.normalize(raw))
                .isInstanceOf(PolicyException.class)
                .extracting(e -> ((PolicyException) e).ruleId())
                .isEqualTo("SEC-02");
    }

    @org.junit.jupiter.api.Test
    void contractWritableOnlyByTestAuthorBeforeFreeze() {
        String p = "src/test/java/app/shortlink/contract/LinkContractTest.java";
        assertThat(new PathPolicy("test-author", false).checkWrite(p).allowed()).isTrue();
        assertThat(new PathPolicy("test-author", true).checkWrite(p).allowed()).isFalse();
        assertThat(new PathPolicy("implementer", false).checkWrite(p).allowed()).isFalse();
        // Even before the freeze the test author cannot touch build config or production code.
        assertThat(new PathPolicy("test-author", false).checkWrite("pom.xml").allowed())
                .isFalse();
        assertThat(new PathPolicy("test-author", false)
                        .checkWrite("src/main/java/app/shortlink/X.java")
                        .allowed())
                .isFalse();
    }

    @org.junit.jupiter.api.Test
    void readsOfGitInternalsDenied() {
        assertThat(implementer.checkRead(".git/config").allowed()).isFalse();
        assertThat(implementer
                        .checkRead("src/main/java/app/shortlink/ShortlinkApplication.java")
                        .allowed())
                .isTrue();
    }

    @org.junit.jupiter.api.Test
    void theSoloBaselineWritesCodeAndDocsButTicketAndContractRulesStillBindIt() {
        var solo = new PathPolicy("solo", true);
        assertThat(solo.checkWrite("src/main/java/app/shortlink/X.java").allowed())
                .isTrue();
        assertThat(solo.checkWrite("README.md").allowed()).isTrue();
        assertThat(solo.checkWrite("docs/adr/0013-x.md").allowed()).isTrue();
        assertThat(solo.checkWrite("pom.xml").allowed()).isFalse();
        assertThat(solo.checkWrite("src/test/java/app/shortlink/contract/LinkContractTest.java")
                        .allowed())
                .isFalse();
        var frozenMain = new PathPolicy("solo", true, java.util.List.of("src/main/**"));
        assertThat(frozenMain.checkWrite("src/main/java/app/shortlink/X.java").allowed())
                .isFalse();
        assertThat(frozenMain.checkWrite("README.md").allowed()).isTrue();
        assertThat(Gateway.ROLE_TOOLS.get("solo")).isEqualTo(Gateway.ROLE_TOOLS.get("implementer"));
    }
}
