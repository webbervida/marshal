package dev.marshal.evidence;

import dev.marshal.engine.NodeStatus;
import dev.marshal.graph.Stage;
import dev.marshal.metrics.Attempt;
import dev.marshal.metrics.Concurrency;
import dev.marshal.metrics.CriticalPath;
import dev.marshal.metrics.Durations;
import dev.marshal.metrics.RunHistory;
import dev.marshal.metrics.StatusSpan;
import dev.marshal.metrics.Window;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The run as a Gantt chart in inline SVG: one lane per node, grouped by stage; a bar per execution
 * attempt colored by outcome; approval waits as pale bars ending in a decision diamond; escalation
 * waits dotted; shaded bands where more than one node ran at once; critical-path attempts outlined.
 * Native {@code <title>} tooltips give exact times without JavaScript.
 */
final class TimelineSvg {

    private static final int WIDTH = 1100;
    private static final int LABEL = 170;
    private static final int RIGHT = 20;
    private static final int LANE = 22;
    private static final int BAR = 12;
    private static final int HEADER = 20;
    private static final int AXIS = 30;
    private static final double MIN_BAR = 2;
    /** Tick steps in seconds; the first giving at most ten ticks is used. */
    private static final long[] STEPS = {
        1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200, 10800, 21600, 43200, 86400, 172800, 604800
    };

    private final RunHistory h;
    private final Instant t0;
    private final double span;
    private final String id;

    private TimelineSvg(RunHistory h, String id) {
        this.h = h;
        this.id = id;
        this.t0 = h.startedAt();
        Instant end = h.finished() ? h.finishedAt() : h.horizon();
        this.span = Math.max(1.0, Duration.between(t0, end).toMillis() / 1000.0);
    }

    static void render(Html out, RunHistory h, String id) {
        new TimelineSvg(h, id).draw(out);
    }

    private double x(Instant t) {
        double s = Duration.between(t0, t).toMillis() / 1000.0;
        return LABEL + Math.max(0, Math.min(1, s / span)) * (WIDTH - LABEL - RIGHT);
    }

    private static String f(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    /** Nodes with something to draw, grouped by stage in SDLC order, each stage in graph order. */
    private Map<Stage, List<String>> lanes() {
        Set<String> drawn = h.attempts().stream().map(Attempt::node).collect(Collectors.toSet());
        h.spans().stream().filter(s -> s.status() == NodeStatus.ESCALATED).forEach(s -> drawn.add(s.node()));
        Map<Stage, List<String>> out = new LinkedHashMap<>();
        for (Stage stage : Stage.values()) {
            List<String> nodes = h.nodes().keySet().stream()
                    .filter(n -> drawn.contains(n) && h.stageOf(n).orElse(null) == stage)
                    .toList();
            if (!nodes.isEmpty()) {
                out.put(stage, nodes);
            }
        }
        return out;
    }

    private void draw(Html out) {
        Map<Stage, List<String>> lanes = lanes();
        int rows = lanes.values().stream().mapToInt(List::size).sum();
        int height = lanes.size() * HEADER + rows * LANE + AXIS + 10;
        int plotTop = 4;
        int plotBottom = height - AXIS;
        Set<String> critical = CriticalPath.of(h).steps().stream()
                .map(a -> a.node() + "#" + a.attempt())
                .collect(Collectors.toSet());

        out.open(
                "svg",
                "viewBox",
                "0 0 " + WIDTH + " " + height,
                "role",
                "img",
                "aria-label",
                "Timeline of run " + h.runId() + ": one lane per node, bars per attempt",
                "class",
                "timeline");
        out.open("defs")
                .open(
                        "pattern",
                        "id",
                        id + "-hatch",
                        "patternUnits",
                        "userSpaceOnUse",
                        "width",
                        "6",
                        "height",
                        "6",
                        "patternTransform",
                        "rotate(45)");
        out.empty("rect", "width", "6", "height", "6", "class", "hatch-bg");
        out.empty("line", "x1", "0", "y1", "0", "x2", "0", "y2", "6", "class", "hatch-line");
        out.close("pattern").close("defs");

        for (Window w : Concurrency.of(running()).overlaps()) {
            out.open(
                    "rect",
                    "x",
                    f(x(w.from())),
                    "y",
                    String.valueOf(plotTop),
                    "width",
                    f(Math.max(1, x(w.to()) - x(w.from()))),
                    "height",
                    String.valueOf(plotBottom - plotTop),
                    "class",
                    "overlap");
            out.el("title", "More than one node running: " + Durations.human(w.length()));
            out.close("rect");
        }
        if (h.replayError() != null) {
            double from = x(h.replayedTo());
            out.open(
                    "rect",
                    "x",
                    f(from),
                    "y",
                    String.valueOf(plotTop),
                    "width",
                    f(Math.max(1, WIDTH - RIGHT - from)),
                    "height",
                    String.valueOf(plotBottom - plotTop),
                    "class",
                    "unreplayed");
            out.el("title", "Not replayable: " + h.replayError());
            out.close("rect");
        }
        axis(out, plotTop, plotBottom);

        int y = plotTop;
        int stageIndex = 0;
        for (var entry : lanes.entrySet()) {
            stageIndex++;
            out.empty(
                    "rect",
                    "x",
                    "0",
                    "y",
                    String.valueOf(y + 3),
                    "width",
                    "4",
                    "height",
                    String.valueOf(HEADER + entry.getValue().size() * LANE - 6),
                    "class",
                    "stage-strip s" + stageIndex);
            out.el(
                    "text",
                    entry.getKey().name().replace('_', ' '),
                    "x",
                    "10",
                    "y",
                    String.valueOf(y + 14),
                    "class",
                    "stage-label");
            y += HEADER;
            for (String node : entry.getValue()) {
                out.empty(
                        "line",
                        "x1",
                        String.valueOf(LABEL),
                        "x2",
                        String.valueOf(WIDTH - RIGHT),
                        "y1",
                        String.valueOf(y + LANE),
                        "y2",
                        String.valueOf(y + LANE),
                        "class",
                        "lane-rule");
                out.el("text", node + kindSuffix(node), "x", "18", "y", String.valueOf(y + 15), "class", "lane-label");
                lane(out, node, y + (LANE - BAR) / 2.0, critical);
                y += LANE;
            }
        }
        out.close("svg");
    }

    private List<Window> running() {
        return h.attempts().stream()
                .filter(a -> a.phase() == Attempt.Phase.EXECUTION)
                .map(Attempt::window)
                .toList();
    }

    private String kindSuffix(String node) {
        var spec = h.nodes().get(node);
        if (spec == null) {
            return "";
        }
        return switch (spec.kind()) {
            case AGENT -> " · " + (spec.role() == null ? "agent" : spec.role());
            case GATE -> " · gate";
            case HUMAN -> " · human";
            case JOIN -> " · join";
            case SYSTEM -> " · system";
        };
    }

    private void lane(Html out, String node, double top, Set<String> critical) {
        for (StatusSpan s : h.spans()) {
            if (s.node().equals(node) && s.status() == NodeStatus.ESCALATED) {
                bar(
                        out,
                        s.from(),
                        s.to(),
                        top,
                        "esc",
                        "ESCALATED, waiting for a person to resolve: " + range(s.from(), s.to()));
            }
        }
        for (Attempt a : h.attempts()) {
            if (!a.node().equals(node)) {
                continue;
            }
            String tip = node + " attempt " + a.attempt() + " " + label(a) + ": " + range(a.start(), a.end())
                    + (a.detail().isEmpty() ? "" : "\n" + Text.excerpt(a.detail(), 300));
            String cp = critical.contains(node + "#" + a.attempt()) ? " cp" : "";
            if (a.phase() == Attempt.Phase.APPROVAL) {
                bar(out, a.start(), a.end(), top, "wait" + cp, tip);
                diamond(out, a, top, tip);
                continue;
            }
            bar(out, a.start(), a.end(), top, outcomeClass(a) + cp, tip);
            if (a.compensated()) {
                double x0 = x(a.start());
                out.empty(
                        "rect",
                        "x",
                        f(x0),
                        "y",
                        f(top),
                        "width",
                        f(Math.max(MIN_BAR, x(a.end()) - x0)),
                        "height",
                        String.valueOf(BAR),
                        "fill",
                        "url(#" + id + "-hatch)",
                        "class",
                        "rolled-back");
            }
        }
    }

    private void bar(Html out, Instant from, Instant to, double top, String cls, String tip) {
        double x0 = x(from);
        out.open(
                "rect",
                "x",
                f(x0),
                "y",
                f(top),
                "width",
                f(Math.max(MIN_BAR, x(to) - x0)),
                "height",
                String.valueOf(BAR),
                "rx",
                "2",
                "class",
                "bar " + cls);
        out.el("title", tip);
        out.close("rect");
    }

    private void diamond(Html out, Attempt a, double top, String tip) {
        double cx = x(a.end());
        double cy = top + BAR / 2.0;
        double r = 7;
        String cls = switch (a.outcome()) {
            case SUCCEEDED -> "dia ok";
            case FAILED -> "dia fail";
            case CANCELLED -> "dia cancel";
            case IN_PROGRESS -> "dia pending";
        };
        out.open(
                "polygon",
                "points",
                f(cx) + "," + f(cy - r) + " " + f(cx + r) + "," + f(cy) + " " + f(cx) + "," + f(cy + r) + " "
                        + f(cx - r) + "," + f(cy),
                "class",
                cls);
        out.el("title", tip);
        out.close("polygon");
    }

    private void axis(Html out, int top, int bottom) {
        long step = STEPS[STEPS.length - 1];
        for (long s : STEPS) {
            if (span / s <= 10) {
                step = s;
                break;
            }
        }
        for (long t = 0; t <= span; t += step) {
            double px = x(t0.plusSeconds(t));
            out.empty(
                    "line",
                    "x1",
                    f(px),
                    "x2",
                    f(px),
                    "y1",
                    String.valueOf(top),
                    "y2",
                    String.valueOf(bottom),
                    "class",
                    "grid");
            out.el(
                    "text",
                    "+" + Durations.human(t * 1000),
                    "x",
                    f(px),
                    "y",
                    String.valueOf(bottom + 16),
                    "class",
                    "tick");
        }
        out.el(
                "text",
                "elapsed since run start (" + Text.time(t0) + ")",
                "x",
                String.valueOf(WIDTH - RIGHT),
                "y",
                String.valueOf(bottom + 28),
                "class",
                "axis-caption");
    }

    static String outcomeClass(Attempt a) {
        return switch (a.outcome()) {
            case SUCCEEDED -> "ok";
            case FAILED -> "fail";
            case CANCELLED -> "cancel";
            case IN_PROGRESS -> "live";
        };
    }

    /** Words for an attempt's outcome, for tooltips and tables. */
    static String label(Attempt a) {
        String base = switch (a.outcome()) {
            case SUCCEEDED -> a.phase() == Attempt.Phase.APPROVAL ? "approved" : "succeeded";
            case FAILED -> a.phase() == Attempt.Phase.APPROVAL ? "rejected" : "failed";
            case CANCELLED -> "cancelled";
            case IN_PROGRESS -> a.phase() == Attempt.Phase.APPROVAL ? "awaiting approval" : "running";
        };
        List<String> notes = new ArrayList<>();
        if (a.compensated()) {
            notes.add("rolled back");
        }
        if (a.starts() > 1) {
            notes.add("re-issued after resume");
        }
        return notes.isEmpty() ? base : base + " (" + String.join(", ", notes) + ")";
    }

    private String range(Instant from, Instant to) {
        return Text.clock(from) + " → " + Text.clock(to) + " UTC (" + Durations.human(Duration.between(from, to)) + ")";
    }
}
