package dev.marshal.evidence;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.metrics.RunHistory;
import dev.marshal.store.Event;
import java.util.List;

/**
 * Deterministic gate results. Holdout results appear only as the failure count the gate recorded;
 * no holdout test name or input is ever shown (the event does not carry one, and none is derived).
 */
final class GatesSection {

    private static final List<String> TYPES = List.of(
            "contract.selfcheck",
            "gate.acceptance",
            "gate.security",
            "gate.quality",
            "gate.review",
            "gate.release_readiness");

    private GatesSection() {}

    static void render(Html out, RunHistory h) {
        List<Event> gates =
                h.events().stream().filter(e -> TYPES.contains(e.type())).toList();
        if (gates.isEmpty()) {
            out.el("p", "No gate has run yet in this run.", "class", "muted");
            return;
        }
        out.open("div", "class", "scroll").open("table", "class", "data");
        out.markup(
                "<thead><tr><th>When</th><th>Node</th><th>Check</th><th>Result</th><th>Details</th></tr></thead><tbody>");
        for (Event e : gates) {
            out.open("tr");
            out.el("td", Text.time(e.at()));
            out.el("td", e.nodeId() + " #" + e.attempt());
            out.el("td", e.type());
            row(out, e.type(), e.payload());
            out.close("tr");
        }
        out.markup("</tbody></table></div>");
    }

    private static void row(Html out, String type, JsonNode p) {
        switch (type) {
            case "gate.acceptance" -> {
                long failures = p.path("failures").asLong();
                long holdout = p.path("holdout_failed").asLong();
                int missing = p.path("contract_missing").size();
                boolean pass = failures == 0 && p.path("skipped").asLong() == 0 && missing == 0;
                result(out, pass);
                out.el(
                        "td",
                        "tests run " + p.path("tests_run").asLong() + ", failed " + failures + ", skipped "
                                + p.path("skipped").asLong() + ", frozen contract tests not executed " + missing
                                + ", holdout tests failed " + holdout + " (holdout names are withheld by design)");
            }
            case "gate.security" -> {
                result(out, p.path("findings").isEmpty());
                list(out, p.path("findings"), "no findings");
            }
            case "gate.quality" -> {
                result(out, p.path("verify_ok").asBoolean());
                out.el(
                        "td",
                        "build verify " + (p.path("verify_ok").asBoolean() ? "passed" : "failed")
                                + "; mutation score (PIT) "
                                + p.path("pit_score").asInt() + "% ("
                                + p.path("pit_killed").asInt() + " of "
                                + p.path("pit_mutations").asInt() + " mutants killed)");
            }
            case "gate.review" -> {
                result(out, p.path("blocking_confirmed").isEmpty());
                out.open("td")
                        .text("blocking (reproduced): "
                                + p.path("blocking_confirmed").size() + "; advisory: "
                                + p.path("advisory").size());
                if (!p.path("blocking_confirmed").isEmpty()
                        || !p.path("advisory").isEmpty()) {
                    out.open("details").el("summary", "findings");
                    list(out, p.path("blocking_confirmed"), null);
                    list(out, p.path("advisory"), null);
                    out.close("details");
                }
                out.close("td");
            }
            case "contract.selfcheck" -> {
                long tests = p.path("tests").asLong();
                long passed = p.path("passed_on_scaffold").asLong();
                result(out, tests > 0 && passed <= tests / 10);
                out.el(
                        "td",
                        tests + " frozen acceptance tests; " + passed
                                + " already passed on the empty scaffold (must be at most 10%)");
            }
            case "gate.release_readiness" -> {
                out.open("td").el("span", "recorded", "class", "pill ok").close("td");
                out.el(
                        "td",
                        "change " + p.path("change_id").asText() + ", risk "
                                + p.path("risk").asText() + ", backout: "
                                + Text.excerpt(p.path("backout").asText(), 160));
            }
            default -> throw new IllegalArgumentException(type);
        }
    }

    private static void result(Html out, boolean pass) {
        out.open("td")
                .el("span", pass ? "pass" : "fail", "class", "pill " + (pass ? "ok" : "fail"))
                .close("td");
    }

    private static void list(Html out, JsonNode items, String empty) {
        if (items.isEmpty()) {
            if (empty != null) {
                out.el("td", empty);
            }
            return;
        }
        boolean cell = empty != null;
        if (cell) {
            out.open("td");
        }
        out.open("ul");
        items.forEach(i -> out.el("li", Text.excerpt(i.asText(), 400)));
        out.close("ul");
        if (cell) {
            out.close("td");
        }
    }
}
