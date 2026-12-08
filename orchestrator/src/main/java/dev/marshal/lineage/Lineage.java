package dev.marshal.lineage;

import com.fasterxml.jackson.databind.JsonNode;
import dev.marshal.store.Event;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decision lineage for one requirement: ticket criterion -> REQ -> owning task -> its commits -> the
 * contract tests that check it -> the gate runs that executed them -> the signed approvals the run passed.
 * Pure: built from the run's events and the spec, plan and contract lock it produced.
 */
public final class Lineage {

    public record Link(String kind, String id, String detail) {}

    private static final Pattern REQ_IN_TEST = Pattern.compile("#req[_-]?0*(\\d+)", Pattern.CASE_INSENSITIVE);

    private Lineage() {}

    public static List<Link> forReq(String req, List<Event> events, JsonNode spec, JsonNode tasks, JsonNode lock) {
        List<Link> out = new ArrayList<>();
        for (JsonNode r : spec.path("reqs")) {
            if (r.path("id").asText().equals(req)) {
                JsonNode src = r.path("source");
                out.add(new Link(
                        "ticket",
                        src.isArray() ? src.toString() : src.asText(),
                        "acceptance criteria this REQ came from"));
                out.add(new Link("req", req, r.path("text").asText()));
            }
        }
        if (out.isEmpty()) {
            out.add(new Link("req", req, "NOT IN SPEC"));
            return out;
        }
        String owner = null;
        for (JsonNode t : tasks.path("tasks")) {
            for (JsonNode q : t.path("reqs")) {
                if (q.asText().equals(req)) {
                    owner = t.path("id").asText();
                    out.add(new Link("task", owner, t.path("title").asText()));
                }
            }
        }
        if (owner != null) {
            for (Event e : events) {
                if (e.type().equals("engine.NodeSucceeded") && owner.equals(e.nodeId())) {
                    out.add(new Link(
                            "commit",
                            e.payload().path("outputs").path("commit").asText(),
                            owner + " attempt " + e.attempt() + " (patch "
                                    + shorten(e.payload()
                                            .path("outputs")
                                            .path("patch")
                                            .asText()) + ")"));
                }
                if (e.type().equals("agent.attempt") && owner.equals(e.nodeId())) {
                    out.add(new Link(
                            "agent",
                            e.modelId() == null ? "?" : e.modelId(),
                            owner + " attempt " + e.attempt() + ": "
                                    + e.payload().path("outcome").asText() + ", prompt " + shorten(e.promptHash())));
                }
            }
        }
        int n = Integer.parseInt(req.replaceAll("\\D", ""));
        Set<String> tests = new LinkedHashSet<>();
        // Locks written since 12/7 list this ticket's own tests; older locks list every frozen test.
        JsonNode lockTests = lock.has("ticket_tests") ? lock.path("ticket_tests") : lock.path("tests");
        for (JsonNode t : lockTests) {
            Matcher m = REQ_IN_TEST.matcher(t.asText());
            if (m.find() && Integer.parseInt(m.group(1)) == n) {
                tests.add(t.asText());
                out.add(new Link("test", t.asText(), "frozen contract test"));
            }
        }
        for (Event e : events) {
            if (e.type().equals("gate.acceptance")) {
                List<String> ran = new ArrayList<>();
                List<String> failed = new ArrayList<>();
                e.payload().path("contract_executed").forEach(x -> {
                    if (tests.contains(x.asText())) {
                        ran.add(x.asText());
                    }
                });
                e.payload().path("contract_failed").forEach(x -> {
                    if (tests.contains(x.asText())) {
                        failed.add(x.asText());
                    }
                });
                if (!ran.isEmpty() || !failed.isEmpty()) {
                    out.add(new Link(
                            "gate",
                            e.nodeId() + "#" + e.attempt(),
                            ran.size() + " ran, " + failed.size() + " failed"
                                    + (failed.isEmpty() ? "" : " " + failed)));
                }
            }
            if (e.type().equals("approval.granted") || e.type().equals("approval.rejected")) {
                out.add(new Link(
                        "approval",
                        e.payload().path("request_id").asText(),
                        e.type().substring(9) + " by "
                                + e.payload().path("principal").asText() + " ("
                                + e.payload().path("role").asText("") + ", profile "
                                + e.payload().path("profile").asText("") + ")"));
            }
        }
        return out;
    }

    public static String render(List<Link> links) {
        StringBuilder sb = new StringBuilder();
        for (Link l : links) {
            sb.append(String.format(Locale.ROOT, "  %-9s %-44s %s%n", l.kind(), l.id(), l.detail()));
        }
        return sb.toString();
    }

    private static String shorten(String s) {
        return s == null || s.length() < 12 ? String.valueOf(s) : s.substring(0, 12);
    }
}
