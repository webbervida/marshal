package dev.marshal.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic impact analysis for a brownfield change, computed from the code before any model reads
 * it: the package import graph, the HTTP routes each controller serves, the tables each migration
 * creates, and which files mention the ticket's terms. The architect gets this as a starting point and
 * states its own prediction; both are scored against the files that actually changed.
 */
public final class ImpactBaseline {

    public record Report(
            Map<String, Set<String>> packageGraph,
            Map<String, List<String>> routes,
            Map<String, Set<String>> tables,
            Map<String, Set<String>> candidates) {

        public Set<String> candidateFiles() {
            return candidates.keySet();
        }
    }

    private static final Pattern PACKAGE = Pattern.compile("^package\\s+([\\w.]+);", Pattern.MULTILINE);
    private static final Pattern IMPORT =
            Pattern.compile("^import\\s+(?:static\\s+)?(app\\.shortlink\\.[\\w.]+)\\.\\w+;", Pattern.MULTILINE);
    private static final Pattern MAPPING = Pattern.compile(
            "@(Get|Post|Put|Patch|Delete|Request)Mapping\\(\\s*(?:value\\s*=\\s*|path\\s*=\\s*)?\"([^\"]*)\"");
    private static final Pattern IMPORTED_CLASS =
            Pattern.compile("^import\\s+(app\\.shortlink\\.[\\w.]+);", Pattern.MULTILINE);

    /** A class-level {@code @RequestMapping("/prefix")}, i.e. one directly before the class declaration. */
    private static final Pattern CLASS_MAPPING = Pattern.compile(
            "@RequestMapping\\(\\s*(?:value\\s*=\\s*|path\\s*=\\s*)?\"([^\"]*)\"\\s*\\)\\s*(?:@\\w+(?:\\([^)]*\\))?\\s*)*"
                    + "(?:public\\s+|final\\s+|abstract\\s+)*class\\s");

    /** CamelCase identifiers with at least two humps, e.g. LinkService (not "Split" or "API"). */
    private static final Pattern NAMED_CLASS = Pattern.compile("\\b[A-Z][a-z0-9]+(?:[A-Z][a-z0-9]+)+\\b");

    private static final Pattern TABLE =
            Pattern.compile("create\\s+table\\s+(?:if\\s+not\\s+exists\\s+)?(\\w+)", Pattern.CASE_INSENSITIVE);
    private static final Set<String> STOP = Set.of(
            "the",
            "and",
            "for",
            "with",
            "that",
            "this",
            "from",
            "into",
            "when",
            "must",
            "should",
            "link",
            "links",
            "owner",
            "api",
            "returns",
            "answers",
            "each",
            "are",
            "not",
            "only",
            "per",
            "all",
            "its",
            "via",
            "about",
            "after",
            "again",
            "answer",
            "before",
            "being",
            "codes",
            "could",
            "every",
            "expected",
            "found",
            "https",
            "instead",
            "other",
            "still",
            "their",
            "there",
            "these",
            "those",
            "under",
            "until",
            "valid",
            "where",
            "which",
            "while",
            "would",
            "status",
            "details",
            "change",
            "changes",
            "existing",
            "false",
            "true",
            "default",
            "optional",
            "unchanged",
            "seconds",
            "actual",
            "steps",
            "description",
            "summary",
            "acceptance",
            "criteria",
            "constraints",
            "additive",
            "example",
            "shortener",
            "unknown",
            "behaviour",
            "behavior",
            "never",
            "always",
            "within",
            "without",
            "using",
            "value",
            "values");

    /** A term found in more than this share of the files is not distinctive. */
    static final double MAX_TERM_DOC_SHARE = 0.15;

    static final int ROUTE_WEIGHT = 3;
    static final int MAX_CANDIDATES = 10;

    /** Candidates scoring below this share of the best file's score are dropped. */
    static final double MIN_SHARE_OF_BEST = 0.35;

    static final int HOP_FROM = 3;

    private ImpactBaseline() {}

    /**
     * Computes the impact baseline of a ticket against the sources.
     *
     * @param sources workspace-relative path -> content, for src/main/** files and migrations
     * @param ticketText the ticket's summary, description and acceptance criteria
     */
    public static Report analyse(Map<String, String> sources, String ticketText) {
        Map<String, Set<String>> graph = new TreeMap<>();
        Map<String, List<String>> routes = new TreeMap<>();
        Map<String, Set<String>> tables = new TreeMap<>();
        Map<String, String> packageOf = new LinkedHashMap<>();
        for (var e : sources.entrySet()) {
            String f = e.getKey();
            String text = e.getValue();
            if (f.endsWith(".java")) {
                Matcher p = PACKAGE.matcher(text);
                String pkg = p.find() ? p.group(1) : "";
                packageOf.put(f, pkg);
                Matcher i = IMPORT.matcher(text);
                while (i.find()) {
                    if (!i.group(1).equals(pkg)) {
                        graph.computeIfAbsent(pkg, k -> new TreeSet<>()).add(i.group(1));
                    }
                }
                Matcher c = CLASS_MAPPING.matcher(text);
                String prefix = c.find() ? c.group(1) : "";
                Matcher m = MAPPING.matcher(text);
                while (m.find()) {
                    if (!prefix.isEmpty()
                            && m.group(1).equals("Request")
                            && m.group(2).equals(prefix)) {
                        continue; // the class-level mapping itself
                    }
                    String path = prefix.isEmpty() || m.group(2).startsWith(prefix) ? m.group(2) : prefix + m.group(2);
                    routes.computeIfAbsent(f, k -> new ArrayList<>())
                            .add(m.group(1).toUpperCase(Locale.ROOT) + " " + path);
                }
            } else if (f.endsWith(".sql")) {
                Matcher t = TABLE.matcher(text);
                while (t.find()) {
                    tables.computeIfAbsent(t.group(1).toLowerCase(Locale.ROOT), k -> new TreeSet<>())
                            .add(f);
                }
            }
        }
        // Ticket terms that are distinctive in this codebase: a word that appears in most files ("link",
        // "found") says nothing about where a change lands.
        Set<String> terms = terms(ticketText);
        Map<String, String> lowered = new TreeMap<>();
        sources.forEach((f, text) -> lowered.put(f, text.toLowerCase(Locale.ROOT) + " " + f.toLowerCase(Locale.ROOT)));
        int maxDocs = Math.max(2, (int) Math.ceil(sources.size() * MAX_TERM_DOC_SHARE));
        Set<String> distinctive = new TreeSet<>();
        for (String term : terms) {
            long docs = lowered.values().stream().filter(t -> t.contains(term)).count();
            if (docs > 0 && docs <= maxDocs) {
                distinctive.add(term);
            }
        }
        Map<String, Set<String>> reasons = new TreeMap<>();
        Map<String, Double> score = new TreeMap<>();
        for (String term : distinctive) {
            long docs = lowered.values().stream().filter(t -> t.contains(term)).count();
            double weight = Math.log((double) sources.size() / docs);
            for (var e : lowered.entrySet()) {
                if (e.getValue().contains(term)) {
                    reasons.computeIfAbsent(e.getKey(), k -> new TreeSet<>()).add("mentions '" + term + "'");
                    score.merge(e.getKey(), weight, Double::sum);
                }
            }
        }
        // Routes the ticket names (e.g. "GET /{code}") point at the controllers that serve them, and one hop
        // down at the application classes those controllers call.
        String ticketLower = ticketText.toLowerCase(Locale.ROOT);
        Map<String, String> fileOfClass = new TreeMap<>();
        packageOf.forEach((f, pkg) ->
                fileOfClass.put(pkg + "." + f.substring(f.lastIndexOf('/') + 1).replace(".java", ""), f));
        double routeWeight = ROUTE_WEIGHT * Math.log(Math.max(2, sources.size()));
        routes.forEach((f, rs) -> {
            for (String route : rs) {
                String path = route.substring(route.indexOf(' ') + 1).toLowerCase(Locale.ROOT);
                if (!path.isEmpty() && !path.equals("/") && ticketLower.contains(path)) {
                    reasons.computeIfAbsent(f, k -> new TreeSet<>()).add("serves " + route + " named in the ticket");
                    score.merge(f, routeWeight, Double::sum);
                    Matcher imp = IMPORTED_CLASS.matcher(sources.get(f));
                    while (imp.find()) {
                        String callee = fileOfClass.get(imp.group(1));
                        if (callee != null && !callee.equals(f)) {
                            String cls = imp.group(1).substring(imp.group(1).lastIndexOf('.') + 1);
                            String ctl = f.substring(f.lastIndexOf('/') + 1).replace(".java", "");
                            reasons.computeIfAbsent(callee, k -> new TreeSet<>())
                                    .add(ctl + " calls " + cls + " for " + route);
                            score.merge(callee, routeWeight / 2, Double::sum);
                        }
                    }
                }
            }
        });
        // A class the ticket names outright ("Split LinkService ...") is where the change lands, however common
        // its name is in imports elsewhere; its importers come in through the hop below.
        Matcher named = NAMED_CLASS.matcher(ticketText);
        while (named.find()) {
            String simple = named.group();
            fileOfClass.forEach((fqcn, f) -> {
                if (fqcn.endsWith("." + simple)) {
                    reasons.computeIfAbsent(f, k -> new TreeSet<>()).add("class " + simple + " is named in the ticket");
                    score.merge(f, routeWeight, Double::sum);
                }
            });
        }
        double best =
                score.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        List<String> ranked = new ArrayList<>(score.keySet());
        ranked.removeIf(f -> score.get(f) < best * MIN_SHARE_OF_BEST);
        ranked.sort((a, b) -> {
            int c = Double.compare(score.get(b), score.get(a));
            return c != 0 ? c : a.compareTo(b);
        });
        Map<String, Set<String>> candidates = new TreeMap<>();
        ranked.stream().limit(MAX_CANDIDATES).forEach(f -> candidates.put(f, reasons.get(f)));
        // One hop, per class: files importing one of the top candidates' classes are likely touched too.
        List<String> top = ranked.stream().limit(HOP_FROM).toList();
        for (String f : top) {
            String pkg = packageOf.getOrDefault(f, "");
            String cls = f.substring(f.lastIndexOf('/') + 1).replace(".java", "");
            if (pkg.isEmpty() || !f.endsWith(".java")) {
                continue;
            }
            String imp = "import " + pkg + "." + cls + ";";
            for (var e : sources.entrySet()) {
                if (candidates.size() >= MAX_CANDIDATES + HOP_FROM * 2) {
                    break;
                }
                if (!candidates.containsKey(e.getKey()) && e.getValue().contains(imp)) {
                    candidates.put(e.getKey(), new TreeSet<>(Set.of("uses " + cls)));
                }
            }
        }
        return new Report(graph, routes, tables, candidates);
    }

    /** Distinctive ticket words (length >= 5, not stop words) and identifiers such as campaign or expiresAt. */
    static Set<String> terms(String ticketText) {
        Set<String> out = new TreeSet<>();
        for (String line : ticketText.split("\n", -1)) {
            // Ticket metadata (key, type, priority, labels, reporter...) says nothing about the code.
            if (line.matches("^(key|type|priority|status|labels|reporter|assignee|id):.*")
                    || line.matches("^\\s*-?\\s*id:.*")) {
                continue;
            }
            String text = line.replaceFirst("^\\s*-?\\s*[a-z_]+:\\s*", " ");
            for (String w : text.toLowerCase(Locale.ROOT).split("[^a-z0-9_]+", 0)) {
                if (w.length() >= 5 && !STOP.contains(w) && !w.matches("\\d+")) {
                    out.add(w);
                }
            }
        }
        return out;
    }

    /** Precision and recall of a predicted file set against the files that actually changed. */
    public record Score(int predicted, int actual, int hits, double precision, double recall) {
        public static Score of(Set<String> predicted, Set<String> actual) {
            Set<String> hit = new TreeSet<>(predicted);
            hit.retainAll(actual);
            double p = predicted.isEmpty() ? 0 : (double) hit.size() / predicted.size();
            double r = actual.isEmpty() ? 0 : (double) hit.size() / actual.size();
            return new Score(predicted.size(), actual.size(), hit.size(), p, r);
        }
    }

    public static String render(Report r) {
        StringBuilder sb =
                new StringBuilder("# Impact baseline (deterministic, computed by the orchestrator from the code)\n\n");
        sb.append(
                "Starting point for the architect; not a decision. Scored against the files that actually change.\n\n");
        sb.append("## Candidate files\n\n");
        r.candidates()
                .forEach((f, why) -> sb.append("- `")
                        .append(f)
                        .append("`: ")
                        .append(String.join("; ", why))
                        .append('\n'));
        sb.append("\n## HTTP routes by controller\n\n");
        r.routes()
                .forEach((f, rs) -> sb.append("- `")
                        .append(f)
                        .append("`: ")
                        .append(String.join(", ", rs))
                        .append('\n'));
        sb.append("\n## Tables and the migrations that create them\n\n");
        r.tables()
                .forEach((t, fs) -> sb.append("- `")
                        .append(t)
                        .append("`: ")
                        .append(String.join(", ", fs))
                        .append('\n'));
        sb.append("\n## Package dependencies\n\n");
        r.packageGraph()
                .forEach((p, deps) -> sb.append("- `")
                        .append(p)
                        .append("` -> ")
                        .append(String.join(", ", deps))
                        .append('\n'));
        return sb.toString();
    }
}
