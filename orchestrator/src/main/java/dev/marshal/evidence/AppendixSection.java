package dev.marshal.evidence;

import dev.marshal.metrics.RunHistory;
import dev.marshal.store.Event;
import dev.marshal.util.Json;

/** Every event of the run, collapsed by default, with a short canonical payload. */
final class AppendixSection {

    static final int PAYLOAD_CHARS = 180;

    private AppendixSection() {}

    static void render(Html out, RunHistory h) {
        out.open("details", "class", "appendix");
        out.el("summary", "All " + h.events().size() + " events of " + h.runId() + " (raw log, payloads shortened)");
        out.open("div", "class", "scroll").open("table", "class", "data raw");
        out.markup("<thead><tr><th class=\"num\">Seq</th><th>Time (UTC)</th><th>Actor</th><th>Type</th><th>Node</th>"
                + "<th>Payload</th></tr></thead><tbody>");
        for (Event e : h.events()) {
            out.open("tr");
            out.el("td", e.seq(), "class", "num");
            out.el("td", Text.time(e.at()).replace(" UTC", ""));
            out.el("td", e.actor());
            out.el("td", e.type());
            out.el("td", e.nodeId() == null ? "" : e.nodeId() + (e.attempt() > 0 ? " #" + e.attempt() : ""));
            out.el("td", Text.excerpt(Json.canonical(e.payload()), PAYLOAD_CHARS), "class", "mono");
            out.close("tr");
        }
        out.markup("</tbody></table></div></details>");
    }
}
