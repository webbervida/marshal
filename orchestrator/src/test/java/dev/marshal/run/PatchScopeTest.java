package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.marshal.gateway.PathPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * An attempt's patch is filtered by git and then checked again here, independently of git, so a subverted filter
 * (an external diff driver set by code the build ran) cannot carry a protected path into the main workspace.
 */
class PatchScopeTest {

    static final String PATCH = """
            diff --git a/src/main/java/app/A.java b/src/main/java/app/A.java
            index 1..2 100644
            --- a/src/main/java/app/A.java
            +++ b/src/main/java/app/A.java
            @@ -1 +1 @@
            -x
            +y
            diff --git a/pom.xml b/pom.xml
            index 1..2 100644
            diff --git a/src/test/java/app/shortlink/review/ProofTest.java b/src/test/java/app/shortlink/review/ProofTest.java
            deleted file mode 100644
            diff --git a/src/main/Old.java b/src/main/New.java
            rename from src/main/Old.java
            rename to src/main/New.java
            """;

    @Test
    void readsEveryPathIncludingRenames() {
        assertThat(Workspace.patchPaths(PATCH))
                .containsExactlyInAnyOrder(
                        "src/main/java/app/A.java",
                        "pom.xml",
                        "src/test/java/app/shortlink/review/ProofTest.java",
                        "src/main/Old.java",
                        "src/main/New.java");
    }

    @Test
    void anUnreadableHeaderFailsClosed() {
        assertThatThrownBy(() -> Workspace.patchPaths("diff --git \"a/x y\" \"b/x y\"\n"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void protectedAndOutOfScopePathsAreViolations() {
        assertThat(PathPolicy.patchViolations("implementer", Workspace.patchPaths(PATCH)))
                .containsExactlyInAnyOrder("pom.xml", "src/test/java/app/shortlink/review/ProofTest.java");
        assertThat(PathPolicy.patchViolations("implementer", List.of("src/main/java/app/A.java")))
                .isEmpty();
        assertThat(PathPolicy.patchViolations("writer", List.of("docs/adr/0001-x.md", "README.md")))
                .containsExactly("docs/adr/0001-x.md");
        assertThat(PathPolicy.patchViolations("implementer", List.of("src/main/../../pom.xml")))
                .hasSize(1);
    }
}
