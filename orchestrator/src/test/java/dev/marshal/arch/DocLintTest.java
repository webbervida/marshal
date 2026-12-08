package dev.marshal.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Shipped documents say what the system is and no more (design rule 8): no compliance claims, no
 * placeholders, nothing personal. Runs over every Markdown file in the repo except run output.
 */
class DocLintTest {

    static final List<Pattern> BANNED = List.of(
            Pattern.compile("\\bcompliant\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bcomplies with\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("17a-4"),
            Pattern.compile("FINRA\\s*3110"),
            Pattern.compile("\\bSOX\\b"),
            Pattern.compile("audit-grade(?! \\()", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bTBD\\b|\\bTODO\\b|\\bFIXME\\b"),
            Pattern.compile("\\$\\s?\\d+\\s?/\\s?h(ou)?r", Pattern.CASE_INSENSITIVE));

    /**
     * Owner-specific terms (personal names, private project names, organisations) are listed one regex per line in
     * the git-ignored file {@code .doclint-private} at the repository root, so the check does not itself publish
     * them. A clone without that file runs only the public patterns above.
     */
    static List<Pattern> privatePatterns(Path root) throws java.io.IOException {
        Path f = root.resolve(".doclint-private");
        if (!Files.exists(f)) {
            return List.of();
        }
        return Files.readAllLines(f).stream()
                .map(String::strip)
                .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                .map(l -> Pattern.compile(l, Pattern.CASE_INSENSITIVE))
                .toList();
    }

    static final Pattern REPO_URLS = Pattern.compile(
            "https://(webbervida\\.github\\.io/marshal|codespaces\\.new/webbervida/marshal|github\\.com/webbervida/marshal)\\b");

    @Test
    void shippedDocsMakeNoClaimsTheyCannotBackAndContainNothingPersonal() throws Exception {
        Path root = Path.of("..").toRealPath();
        List<Pattern> banned = new ArrayList<>(BANNED);
        banned.addAll(privatePatterns(root));
        List<String> hits = new ArrayList<>();
        int scanned = 0;
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".md")).toList()) {
                String rel = root.relativize(p).toString();
                if (rel.startsWith("runs/") || rel.contains("/target/") || rel.startsWith("recordings/")) {
                    continue;
                }
                scanned++;
                List<String> lines = Files.readAllLines(p);
                for (int i = 0; i < lines.size(); i++) {
                    // The repository's own public addresses are the only allowed occurrence of the owner's handle.
                    String line = REPO_URLS.matcher(lines.get(i)).replaceAll("<repo-url>");
                    for (Pattern b : banned) {
                        if (b.matcher(line).find()) {
                            hits.add(rel + ":" + (i + 1) + " [" + b.pattern() + "] "
                                    + lines.get(i).strip());
                        }
                    }
                }
            }
        }
        assertThat(scanned).as("documents scanned").isGreaterThanOrEqualTo(10);
        assertThat(hits).as("doc lint").isEmpty();
    }

    static final Pattern LINK = Pattern.compile("\\]\\(([^)#\\s]+)(#[^)]*)?\\)");

    @Test
    void everyRelativeLinkInShippedDocsResolves() throws Exception {
        Path root = Path.of("..").toRealPath();
        List<String> broken = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".md")).toList()) {
                String rel = root.relativize(p).toString();
                if (rel.startsWith("runs/")
                        || rel.contains("/target/")
                        || rel.startsWith("recordings/")
                        || rel.startsWith("prompts/")) {
                    continue;
                }
                var m = LINK.matcher(Files.readString(p));
                while (m.find()) {
                    String target = m.group(1);
                    if (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("mailto:")) {
                        continue;
                    }
                    if (!Files.exists(p.getParent().resolve(target).normalize())) {
                        broken.add(rel + " -> " + target);
                    }
                }
            }
        }
        assertThat(broken).as("broken relative links").isEmpty();
    }

    @Test
    void lintCatchesWhatItShould() {
        String bad = "This system is SOX compliant and audit-grade.".toLowerCase(Locale.ROOT);
        assertThat(BANNED.stream().filter(p -> p.matcher(bad).find()).count()).isGreaterThanOrEqualTo(2);
    }
}
