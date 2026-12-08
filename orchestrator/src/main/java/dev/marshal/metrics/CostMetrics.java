package dev.marshal.metrics;

import dev.marshal.metrics.Metric.Unit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Tokens, list-price dollars and cache-read ratio, in total, per stage and per role. Every distinct
 * agent session counts, including stale and crash-re-executed ones: their tokens were really spent.
 */
final class CostMetrics {

    private CostMetrics() {}

    static List<Metric> of(List<RunHistory> runs) {
        List<Tagged> sessions = new ArrayList<>();
        for (RunHistory h : runs) {
            h.audit("agent.attempt").stream()
                    .map(AgentSession::of)
                    .forEach(s -> sessions.add(
                            new Tagged(s, h.stageOf(s.node()).map(Enum::name).orElse("UNKNOWN"))));
        }
        List<Metric> out = new ArrayList<>(group("total", sessions, t -> "all", runs));
        out.addAll(group("stage", sessions, Tagged::stage, runs));
        out.addAll(group("role", sessions, t -> t.session().role(), runs));
        return out;
    }

    private record Tagged(AgentSession session, String stage) {}

    private static List<Metric> group(
            String dimension, List<Tagged> sessions, Function<Tagged, String> key, List<RunHistory> runs) {
        Map<String, List<AgentSession>> groups = new LinkedHashMap<>();
        sessions.forEach(t ->
                groups.computeIfAbsent(key.apply(t), k -> new ArrayList<>()).add(t.session()));
        if (groups.isEmpty()) {
            groups.put("all", List.of());
        }
        List<Metric> out = new ArrayList<>();
        groups.forEach((group, list) -> {
            String suffix = dimension.equals("total") ? "" : "[" + dimension + "=" + group + "]";
            String pop = Population.of(
                    list.size() + " agent sessions"
                            + (dimension.equals("total") ? "" : " with " + dimension + " " + group),
                    runs);
            long tokens = list.stream().mapToLong(AgentSession::tokens).sum();
            long in = list.stream().mapToLong(AgentSession::tokensIn).sum();
            long cache = list.stream().mapToLong(AgentSession::cacheRead).sum();
            double usd = list.stream().mapToDouble(AgentSession::listPriceUsd).sum();
            out.add(new Metric(
                    "cost.tokens" + suffix,
                    (double) tokens,
                    Unit.TOKENS,
                    "Input (including cache creation) plus output tokens, excluding cache reads.",
                    pop,
                    list.size()));
            out.add(new Metric(
                    "cost.list_usd" + suffix,
                    usd,
                    Unit.USD,
                    "Spend at the provider's public list price as reported by each session (not the plan actually billed).",
                    pop,
                    list.size()));
            out.add(new Metric(
                    "cost.cache_read_ratio" + suffix,
                    in + cache == 0 ? null : (double) cache / (in + cache),
                    Unit.RATIO,
                    "Cache-read tokens divided by all input tokens (cache reads plus input).",
                    pop,
                    list.size()));
        });
        return out;
    }
}
