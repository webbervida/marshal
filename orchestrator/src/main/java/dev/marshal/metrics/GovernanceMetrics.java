package dev.marshal.metrics;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.store.Event;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Policy denials, tamper attempts and the reviewer's precision proxy. */
final class GovernanceMetrics {

    /** Marker the join gate appends to a blocking finding whose reproducing test did not fail. */
    static final String DOWNGRADED = "[downgraded:";

    private GovernanceMetrics() {}

    static List<Metric> of(List<RunHistory> runs) {
        List<Metric> out = new ArrayList<>();
        out.addAll(denials(runs));
        out.addAll(tamper(runs));
        out.addAll(review(runs));
        return out;
    }

    private static List<Metric> denials(List<RunHistory> runs) {
        long calls =
                runs.stream().mapToLong(h -> h.audit("gateway.call").size()).sum();
        Map<String, Long> byRule = new TreeMap<>();
        runs.forEach(h -> Denial.of(h).forEach(d -> byRule.merge(d.rule(), 1L, Long::sum)));
        long total = byRule.values().stream().mapToLong(Long::longValue).sum();
        String pop = Population.of("distinct gateway.call records", runs);
        List<Metric> out = new ArrayList<>();
        out.add(Metric.ratio("policy.denial_rate", total, calls, "Share of agent tool calls the gateway denied.", pop));
        out.add(Metric.count("policy.denials", total, "Tool calls the gateway denied (verdict DENY).", pop, calls));
        byRule.forEach((rule, n) -> out.add(Metric.count(
                "policy.denials[" + rule + "]", n, "Tool calls denied under policy rule " + rule + ".", pop, calls)));
        return out;
    }

    private static List<Metric> tamper(List<RunHistory> runs) {
        long protectedPaths = runs.stream()
                .mapToLong(h -> Denial.of(h).stream()
                        .filter(d -> d.rule().equals(Denial.PROTECTED_PATHS))
                        .count())
                .sum();
        long contract =
                runs.stream().mapToLong(h -> h.audit("contract.tamper").size()).sum();
        long disputes =
                runs.stream().mapToLong(h -> h.audit("test.disputed").size()).sum();
        String pop = Population.runs(runs);
        long total = protectedPaths + contract + disputes;
        return List.of(
                Metric.count(
                        "tamper.attempts",
                        total,
                        "SEC-03 protected-path denials plus contract.tamper detections plus test.disputed requests.",
                        pop,
                        total),
                Metric.count(
                        "tamper.protected_path_denials", protectedPaths, "Tool calls denied under SEC-03.", pop, total),
                Metric.count(
                        "tamper.contract_changed",
                        contract,
                        "Acceptance-gate runs that found the frozen contract differing from its lock.",
                        pop,
                        total),
                Metric.count(
                        "tamper.tests_disputed",
                        disputes,
                        "Times an agent disputed a frozen test instead of satisfying it.",
                        pop,
                        total));
    }

    /** Finding ids are renumbered every round; the reproducing test identifies the defect. */
    static String defectKey(String finding) {
        int at = finding.lastIndexOf("(repro: ");
        return at >= 0 ? finding.substring(at) : finding;
    }

    /**
     * Confirmed findings are counted once each across all review rounds; advisory findings come from the latest
     * gate.review, because every join attempt re-judges the same findings file.
     */
    private static List<Metric> review(List<RunHistory> runs) {
        long confirmed = 0;
        long advisory = 0;
        long downgraded = 0;
        long reviews = 0;
        for (RunHistory h : runs) {
            List<Event> all = h.audit("gate.review");
            if (all.isEmpty()) {
                continue;
            }
            reviews++;
            // Confirmed findings: distinct across every review round (each round may confirm new ones).
            java.util.Set<String> ids = new java.util.TreeSet<>();
            for (Event r : all) {
                r.payload().path("blocking_confirmed").forEach(f -> ids.add(defectKey(f.asText())));
            }
            confirmed += ids.size();
            JsonNode p = all.getLast().payload();
            for (JsonNode a : p.path("advisory")) {
                advisory++;
                downgraded += a.asText().contains(DOWNGRADED) ? 1 : 0;
            }
        }
        String pop =
                Population.of("the gate.review rounds of each run that reached review (" + reviews + " runs)", runs);
        return List.of(
                Metric.count(
                        "review.blocking_confirmed",
                        confirmed,
                        "Distinct defects (by reproducing test) the reviewer proved with a test that failed on the candidate, across all rounds.",
                        pop,
                        reviews),
                Metric.count(
                        "review.advisory",
                        advisory,
                        "Reviewer findings treated as advisory, including blocking claims downgraded for not reproducing.",
                        pop,
                        reviews),
                Metric.ratio(
                        "review.precision_proxy",
                        confirmed,
                        confirmed + downgraded,
                        "Of findings the reviewer called blocking with a reproducing test, the share whose test actually failed.",
                        pop));
    }
}
