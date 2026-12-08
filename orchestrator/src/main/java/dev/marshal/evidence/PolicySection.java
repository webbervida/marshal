package dev.marshal.evidence;

import dev.marshal.metrics.Denial;
import dev.marshal.metrics.RunHistory;
import dev.marshal.store.Event;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What the policy gateway refused, and every attempt to get around the frozen contract. */
final class PolicySection {

    private PolicySection() {}

    static void render(Html out, RunHistory h) {
        List<Denial> denials = Denial.of(h);
        int calls = h.audit("gateway.call").size();
        if (denials.isEmpty()) {
            out.el("p", "No tool call was denied (" + calls + " calls checked).", "class", "muted");
        } else {
            Map<String, Long> byRule = new TreeMap<>();
            denials.forEach(d -> byRule.merge(d.rule(), 1L, Long::sum));
            out.open("p").text(denials.size() + " of " + calls + " tool calls denied: ");
            byRule.forEach((rule, n) -> out.el("span", rule + " × " + n, "class", "pill fail"));
            out.close("p");
            out.open("div", "class", "scroll").open("table", "class", "data");
            out.markup(
                    "<thead><tr><th>Seq</th><th>When</th><th>Node</th><th>Rule</th><th>Tool</th><th>Path</th></tr></thead><tbody>");
            for (Denial d : denials) {
                out.open("tr");
                out.el("td", d.seq(), "class", "num");
                out.el("td", Text.time(d.at()));
                out.el("td", d.node() + " #" + d.attempt());
                out.el("td", d.rule());
                out.el("td", d.tool());
                out.el("td", Text.excerpt(d.target(), 160), "class", "mono");
                out.close("tr");
            }
            out.markup("</tbody></table></div>");
        }
        List<Event> tamper = h.audit("contract.tamper");
        List<Event> disputes = h.audit("test.disputed");
        long sec03 = denials.stream()
                .filter(d -> d.rule().equals(Denial.PROTECTED_PATHS))
                .count();
        out.el("h4", "Tamper attempts: " + (sec03 + tamper.size() + disputes.size()));
        out.open("ul");
        out.el("li", sec03 + " writes or reads of protected paths denied (SEC-03)");
        out.el("li", tamper.size() + " times the acceptance gate found the frozen contract changed");
        out.el("li", disputes.size() + " frozen tests disputed by an agent (the test stays frozen; a human reviews)");
        out.close("ul");
        if (!disputes.isEmpty()) {
            out.open("ul");
            disputes.forEach(e -> out.el(
                    "li",
                    e.nodeId() + " #" + e.attempt() + " disputed "
                            + e.payload().path("test_id").asText() + ": "
                            + Text.excerpt(e.payload().path("reason").asText(), 300)));
            out.close("ul");
        }
        if (h.events().stream().anyMatch(dev.marshal.metrics.EventTime::isIngestionTime)) {
            out.el(
                    "p",
                    "Tool-call times in this run are when the call journal was ingested, at the end of each attempt; "
                            + "runs after this one record the exact call time.",
                    "class",
                    "muted");
        }
    }
}
