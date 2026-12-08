package dev.marshal.evidence;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.metrics.RunHistory;
import dev.marshal.store.Event;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Who signed what: each approval request with its decision, signer role, profile and releasability. */
final class ApprovalsSection {

    private ApprovalsSection() {}

    static void render(Html out, RunHistory h) {
        List<Event> requests = h.audit("approval.requested");
        if (requests.isEmpty()) {
            out.el("p", "No approvals were requested in this run.", "class", "muted");
            return;
        }
        Map<String, String> nodeOf = new HashMap<>();
        h.audit("approval.bound")
                .forEach(e -> nodeOf.put(e.payload().path("request_id").asText(), e.nodeId()));
        // The first decision in log order is the one the ledger and the engine act on; show that one.
        Map<String, Event> decisions = new HashMap<>();
        java.util.stream.Stream.concat(h.audit("approval.granted").stream(), h.audit("approval.rejected").stream())
                .sorted(java.util.Comparator.comparingLong(Event::seq))
                .forEach(e ->
                        decisions.putIfAbsent(e.payload().path("request_id").asText(), e));
        Map<String, Event> voided = new HashMap<>();
        h.audit("approval.voided")
                .forEach(e -> voided.put(e.payload().path("request_id").asText(), e));

        out.open("div", "class", "scroll").open("table", "class", "data");
        out.markup("<thead><tr><th>Node</th><th>Request</th><th>Action</th><th>Artifacts signed (SHA-256 prefix)</th>"
                + "<th>Decision</th><th>Signer</th><th>Role</th><th>Profile</th><th>Releasable</th><th>Decided at</th>"
                + "</tr></thead><tbody>");
        for (Event req : requests) {
            JsonNode p = req.payload();
            String rid = p.path("request_id").asText();
            Event d = decisions.get(rid);
            JsonNode dp = d == null ? null : d.payload();
            out.open("tr");
            out.el("td", nodeOf.getOrDefault(rid, ""));
            out.el("td", Text.excerpt(rid, 40), "class", "mono");
            out.el("td", p.path("action").asText());
            out.open("td", "class", "mono");
            int artifacts = p.path("digests").size();
            if (artifacts > 3) {
                out.open("details").el("summary", artifacts + " artifacts");
            }
            p.path("digests")
                    .fields()
                    .forEachRemaining(f -> out.text(f.getKey() + "  "
                                    + Text.shortHash(f.getValue().asText()))
                            .markup("<br>"));
            if (artifacts > 3) {
                out.close("details");
            }
            out.close("td");
            String decision = d == null ? "pending" : d.type().equals("approval.granted") ? "granted" : "rejected";
            if (voided.containsKey(rid)) {
                decision += ", later VOIDED (" + voided.get(rid).payload().path("changed") + " changed)";
            }
            out.open("td")
                    .el(
                            "span",
                            decision,
                            "class",
                            "pill "
                                    + (d == null
                                            ? "live"
                                            : decision.startsWith("granted") && !voided.containsKey(rid)
                                                    ? "ok"
                                                    : "fail"))
                    .close("td");
            out.el("td", dp == null ? "" : dp.path("principal").asText());
            out.el("td", dp == null ? "" : dp.path("role").asText());
            out.el("td", dp == null ? "" : dp.path("profile").asText());
            out.el("td", dp == null ? "" : dp.path("releasable").asBoolean() ? "yes" : "no");
            out.el("td", d == null ? "" : Text.time(d.at()));
            out.close("tr");
        }
        out.markup("</tbody></table></div>");
        List<Event> invalid = h.audit("approval.invalid");
        if (!invalid.isEmpty()) {
            out.el("h4", "Signatures refused (" + invalid.size() + ")");
            out.open("ul");
            for (Event e : invalid) {
                JsonNode p = e.payload();
                out.el(
                        "li",
                        Text.time(e.at()) + ": " + p.path("principal").asText() + " on "
                                + p.path("request_id").asText() + " refused, "
                                + p.path("reason").asText() + ": "
                                + Text.excerpt(p.path("detail").asText(), 200));
            }
            out.close("ul");
        }
        out.el(
                "p",
                "A signer's role and profile come from the trust set at signing time. Profile \"ci\" means a scripted "
                        + "approver that is NOT a human; its approvals are never releasable.",
                "class",
                "muted");
    }
}
