package dev.marshal.evidence;

import dev.marshal.metrics.AgentSession;
import dev.marshal.metrics.Attempt;
import dev.marshal.metrics.Durations;
import dev.marshal.metrics.RunHistory;
import java.util.List;

/** One row per attempt, with what the agent session actually used and cost. */
final class AttemptsTable {

    private AttemptsTable() {}

    static void render(Html out, RunHistory h) {
        out.open("div", "class", "scroll").open("table", "class", "data");
        out.markup("<thead><tr><th>Node</th><th>Stage</th><th>#</th><th>Role</th><th>Model used</th><th>Effort</th>"
                + "<th class=\"num\">Seconds</th><th class=\"num\">Tokens</th><th class=\"num\">List $</th><th>Outcome</th>"
                + "<th>Feedback / decision</th></tr></thead><tbody>");
        for (Attempt a : h.attempts()) {
            List<AgentSession> s = a.sessions();
            AgentSession first = s.isEmpty() ? null : s.getFirst();
            out.open("tr");
            out.el("td", a.node());
            out.el("td", h.stageOf(a.node()).map(Enum::name).orElse("?"));
            out.el("td", a.attempt());
            out.el("td", first != null ? first.role() : kind(h, a));
            out.open("td");
            if (first != null) {
                out.text(modelsUsed(first));
                if (!first.modelsUsed().isEmpty() && !first.modelsUsed().contains(first.requestedModel())) {
                    out.el("span", " (requested " + first.requestedModel() + ")", "class", "warn");
                }
            }
            out.close("td");
            out.el("td", first != null ? first.effort() : "");
            out.el(
                    "td",
                    Durations.human(a.duration()),
                    "class",
                    "num",
                    "title",
                    first != null
                            ? "agent-reported seconds: "
                                    + s.stream()
                                            .mapToLong(AgentSession::seconds)
                                            .sum()
                            : "");
            out.el(
                    "td",
                    s.isEmpty()
                            ? ""
                            : Text.number(
                                    s.stream().mapToLong(AgentSession::tokens).sum()),
                    "class",
                    "num");
            out.el(
                    "td",
                    s.isEmpty()
                            ? ""
                            : Text.usd(s.stream()
                                    .mapToDouble(AgentSession::listPriceUsd)
                                    .sum()),
                    "class",
                    "num");
            String label = a.outcome() == Attempt.Outcome.IN_PROGRESS && h.replayError() != null
                    ? "unknown (log not replayable past here)"
                    : TimelineSvg.label(a);
            out.open("td")
                    .el(
                            "span",
                            label + (s.size() > 1 ? ", " + s.size() + " sessions" : ""),
                            "class",
                            "pill " + TimelineSvg.outcomeClass(a))
                    .close("td");
            out.el("td", Text.excerpt(a.detail(), 240), "class", "excerpt", "title", Text.excerpt(a.detail(), 2000));
            out.close("tr");
        }
        out.markup("</tbody></table></div>");
    }

    private static String modelsUsed(AgentSession s) {
        return s.modelsUsed().isEmpty() ? s.requestedModel() + " (unconfirmed)" : String.join(", ", s.modelsUsed());
    }

    private static String kind(RunHistory h, Attempt a) {
        var spec = h.nodes().get(a.node());
        return spec == null ? "" : spec.kind().name().toLowerCase(java.util.Locale.ROOT);
    }
}
