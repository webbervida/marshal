package dev.marshal.evidence;

import dev.marshal.metrics.Metric;
import java.util.List;

/** The metrics table: value, sample size, population and definition for each. */
final class MetricsSection {

    private MetricsSection() {}

    static void render(Html out, List<Metric> metrics) {
        out.open("div", "class", "scroll").open("table", "class", "data metrics");
        out.markup("<thead><tr><th>Metric</th><th class=\"num\">Value</th><th class=\"num\">n</th><th>Definition</th>"
                + "<th>Population</th></tr></thead><tbody>");
        for (Metric m : metrics) {
            out.open("tr");
            out.el("td", m.name(), "class", "mono");
            out.el("td", m.display(), "class", "num" + (m.value() == null ? " muted" : ""));
            out.el("td", m.n(), "class", "num");
            out.el("td", m.definition());
            out.el("td", m.population(), "class", "muted");
            out.close("tr");
        }
        out.markup("</tbody></table></div>");
    }
}
