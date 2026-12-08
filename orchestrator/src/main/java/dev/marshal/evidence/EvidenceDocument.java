package dev.marshal.evidence;

import dev.marshal.metrics.Attempt;
import dev.marshal.metrics.Metric;
import dev.marshal.metrics.MetricsReport;
import dev.marshal.metrics.RunHistory;
import dev.marshal.metrics.RunOutcome;
import dev.marshal.store.VerifyReport;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Renders the evidence report: one self-contained HTML document with no network references. The
 * Content-Security-Policy forbids every fetch, script and external style, so even a value that
 * slipped through escaping could not load anything. All content is readable without JavaScript;
 * expandable parts use {@code <details>}.
 */
public final class EvidenceDocument {

    private static final String CSP =
            "default-src 'none'; style-src 'unsafe-inline'; img-src data:; " + "base-uri 'none'; form-action 'none'";

    private EvidenceDocument() {}

    /**
     * Renders the evidence document for a set of runs.
     *
     * @param histories the runs, in display order
     * @param chains each run's chain verification, by run id
     * @param generatedAt shown in the header; passed in so output is reproducible
     */
    public static String render(List<RunHistory> histories, Map<String, VerifyReport> chains, Instant generatedAt) {
        MetricsReport report = MetricsReport.of(histories);
        List<RunEvidence> runs = histories.stream()
                .map(h -> new RunEvidence(
                        h,
                        chains.get(h.runId()),
                        report.scopes().stream()
                                .filter(s -> s.name().equals(h.runId()))
                                .findFirst()
                                .orElseThrow()
                                .metrics()))
                .toList();
        Html out = new Html();
        out.markup("<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\">");
        out.empty("meta", "http-equiv", "Content-Security-Policy", "content", CSP);
        out.empty("meta", "name", "viewport", "content", "width=device-width, initial-scale=1");
        out.el(
                "title",
                "Marshal evidence: "
                        + String.join(
                                ", ", histories.stream().map(RunHistory::runId).toList()));
        out.open("style").markup(Style.CSS).close("style");
        out.markup("</head><body><main>");
        header(out, runs, report, generatedAt);
        for (RunEvidence r : runs) {
            run(out, r);
        }
        if (report.scopes().size() > 1) {
            out.el("h2", "Metrics pooled across all runs", "id", "pooled");
            MetricsSection.render(out, report.scopes().getLast().metrics());
        }
        out.markup("</main></body></html>\n");
        return out.toString();
    }

    private static void header(Html out, List<RunEvidence> runs, MetricsReport report, Instant generatedAt) {
        out.el("h1", "Marshal evidence report");
        out.el(
                "p",
                "Marshal is a deterministic orchestrator that runs AI coding agents through a fixed software-delivery "
                        + "workflow (requirements, design, implementation, testing, documentation, release readiness), with "
                        + "policy-checked tools, independent test gates and cryptographically signed human approvals. Every step it "
                        + "takes is written to a tamper-evident, hash-chained event log, and this report is computed only from that log.",
                "class",
                "lede");
        out.el(
                "p",
                "Generated " + Text.time(generatedAt)
                        + ". Read top to bottom: the run table says how each run ended and "
                        + "whether its log is intact; each run's timeline shows who did what and when; approvals, gate results and "
                        + "policy denials follow; the metrics table defines every number; the raw log is at the end.",
                "class",
                "muted");
        out.open("div", "class", "scroll").open("table", "class", "data");
        out.markup(
                "<thead><tr><th>Run</th><th>Outcome</th><th>Log chain</th><th class=\"num\">Events</th><th>Started</th>"
                        + "<th>Event types</th></tr></thead><tbody>");
        for (RunEvidence r : runs) {
            RunOutcome o = report.runs().stream()
                    .filter(x -> x.runId().equals(r.runId()))
                    .findFirst()
                    .orElseThrow();
            out.open("tr");
            out.open("td")
                    .open("a", "href", "#" + r.anchor())
                    .text(r.runId())
                    .close("a")
                    .close("td");
            out.open("td")
                    .el("span", outcome(o), "class", "pill " + outcomeClass(o))
                    .close("td");
            out.open("td")
                    .el("span", chain(r.chain()), "class", "pill " + (r.chain().ok() ? "ok" : "fail"))
                    .close("td");
            out.el("td", Text.number(r.history().events().size()), "class", "num");
            out.el("td", Text.time(r.history().startedAt()));
            out.open("td").open("details").el("summary", typeCounts(r.history()).size() + " types");
            typeCounts(r.history()).forEach((t, n) -> out.text(t + " × " + n).markup("<br>"));
            out.close("details").close("td");
            out.close("tr");
        }
        out.markup("</tbody></table></div>");
    }

    private static void run(Html out, RunEvidence r) {
        RunHistory h = r.history();
        out.el("h2", "Run " + h.runId(), "id", r.anchor());
        out.open("nav");
        for (String[] link : new String[][] {
            {"timeline", "Timeline"},
            {"attempts", "Attempts"},
            {"approvals", "Approvals"},
            {"gates", "Gates"},
            {"policy", "Policy"},
            {"metrics", "Metrics"},
            {"log", "Raw log"}
        }) {
            out.el("a", link[1], "href", "#" + r.anchor() + "-" + link[0]);
        }
        out.close("nav");
        if (h.replayError() != null) {
            out.el(
                    "p",
                    "WARNING: this run's log could not be replayed past " + h.replayError() + ". The scheduler state, "
                            + "timeline, attempts and metrics below stop at that event; approvals, gates, policy and the raw log cover "
                            + "the whole log.",
                    "class",
                    "warn");
        }
        tiles(out, r);

        out.el("h3", "Timeline", "id", r.anchor() + "-timeline");
        legend(out);
        out.open("div", "class", "scroll");
        TimelineSvg.render(out, h, r.anchor());
        out.close("div");
        out.el(
                "p",
                "Hover a bar for exact times and feedback. Outlined bars form the critical path, the chain of steps that "
                        + "set the run's length.",
                "class",
                "muted");

        out.el("h3", "Attempts", "id", r.anchor() + "-attempts");
        AttemptsTable.render(out, h);
        out.el("h3", "Approvals", "id", r.anchor() + "-approvals");
        ApprovalsSection.render(out, h);
        out.el("h3", "Gate results", "id", r.anchor() + "-gates");
        GatesSection.render(out, h);
        out.el("h3", "Policy and tamper attempts", "id", r.anchor() + "-policy");
        PolicySection.render(out, h);
        out.el("h3", "Metrics", "id", r.anchor() + "-metrics");
        MetricsSection.render(out, r.metrics());
        out.el("h3", "Raw event log", "id", r.anchor() + "-log");
        AppendixSection.render(out, h);
    }

    private static void tiles(Html out, RunEvidence r) {
        out.open("div", "class", "tiles");
        tile(
                out,
                "Status",
                r.history().replayError() != null
                        ? "UNKNOWN (replay incomplete)"
                        : r.history().status().name() + (r.history().finished() ? "" : " (in progress)"));
        tile(out, r.history().finished() ? "Wall clock" : "Elapsed so far", value(r.metrics(), "latency.wall"));
        tile(out, "Waiting on people", value(r.metrics(), "latency.human_wait"));
        tile(out, "Agent spend (list price)", value(r.metrics(), "cost.list_usd"));
        tile(
                out,
                "Attempts",
                String.valueOf(r.history().attempts().stream()
                        .filter(a -> a.phase() == Attempt.Phase.EXECUTION)
                        .count()));
        tile(out, "Policy denials", value(r.metrics(), "policy.denials"));
        out.close("div");
    }

    private static void tile(Html out, String key, String value) {
        out.open("div", "class", "tile")
                .el("div", key, "class", "k")
                .el("div", value, "class", "v")
                .close("div");
    }

    private static String value(List<Metric> metrics, String name) {
        return metrics.stream()
                .filter(m -> m.name().equals(name))
                .findFirst()
                .map(Metric::display)
                .orElse("n/a");
    }

    private static void legend(Html out) {
        out.open("div", "class", "legend");
        String[][] items = {
            {"var(--good)", "succeeded / approved"},
            {"var(--critical)", "failed / rejected"},
            {"var(--neutral)", "cancelled"},
            {"var(--live)", "running now"},
            {"var(--wait)", "waiting for approval"},
            {"var(--esc)", "escalated to a person"},
            {"var(--overlap)", "nodes running in parallel"},
            {"var(--unreplayed)", "beyond the replayable log"}
        };
        for (String[] item : items) {
            out.open("span")
                    .open("i", "style", "background:" + item[0])
                    .close("i")
                    .text(item[1])
                    .close("span");
        }
        out.el("span", "hatched = rolled back (saga compensation)  ◆ = approval decision");
        out.close("div");
    }

    private static Map<String, Integer> typeCounts(RunHistory h) {
        Map<String, Integer> counts = new TreeMap<>();
        h.events().forEach(e -> counts.merge(e.type(), 1, Integer::sum));
        return counts;
    }

    private static String outcome(RunOutcome o) {
        if (o.replayError() != null) {
            return "UNKNOWN: replay stopped at " + Text.excerpt(o.replayError(), 140) + " (last replayed status "
                    + o.status() + ")";
        }
        return o.status()
                + (o.finished() ? "" : " (in progress)")
                + (o.humanRescued() ? ", human rescue" : "")
                + (o.reason() == null ? "" : ": " + Text.excerpt(o.reason(), 120));
    }

    private static String outcomeClass(RunOutcome o) {
        if (o.replayError() != null) {
            return "fail";
        }
        return switch (o.status()) {
            case SUCCEEDED -> "ok";
            case FAILED, NEEDS_HUMAN -> "fail";
            case STOPPED_SAFE -> "cancel";
            default -> "live";
        };
    }

    static String chain(VerifyReport report) {
        return switch (report) {
            case VerifyReport.Intact i -> "intact (" + i.eventsChecked() + " events verified)";
            case VerifyReport.Broken b ->
                "BROKEN at seq " + b.seq() + ": " + b.reason() + " (" + Text.excerpt(b.detail(), 120) + "); first "
                        + b.eventsChecked() + " events intact";
        };
    }
}
