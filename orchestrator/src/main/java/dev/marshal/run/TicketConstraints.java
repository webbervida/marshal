package dev.marshal.run;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Machine-readable constraints a brownfield ticket places on the change, enforced twice: as extra
 * write denials in the gateway (agents cannot make the forbidden edit) and as gate checks on the
 * final diff (defense in depth).
 *
 * <pre>
 * constraints:
 *   frozen_paths: ["src/main/**"]     # e.g. a tests-and-docs-only change
 *   frozen_existing_tests: true       # behaviour-preserving refactor: PASS_TO_PASS suite unchanged
 *   api: unchanged | additive         # structural OpenAPI policy (paths, methods, response codes)
 *   feature_flag: shortlink.features.x  # the change ships dark: this property must default to false
 *   contract: reproduce | characterization
 *       # reproduce (default): the new contract must FAIL on the base (new behaviour, or a bug reproduced first)
 *       # characterization: a behaviour-preserving change; the contract pins today's HTTP behaviour and must
 *       #   PASS completely on the base, so the change is held to keeping it green
 *   mutation_score: {min_change: 0}   # T4 measures PIT on the base too; the change must move the score
 *                                     # by at least this many percentage points (0 = must not drop)
 * </pre>
 * A ticket may also set {@code emergency: true} (break-glass through a change freeze; flagged and
 * requiring a retrospective approval).
 */
public record TicketConstraints(
        List<String> frozenPaths,
        boolean frozenExistingTests,
        String api,
        String featureFlag,
        boolean emergency,
        String contract,
        Integer mutationMinChange) {

    public static final String REPRODUCE = "reproduce";
    public static final String CHARACTERIZATION = "characterization";

    public static final TicketConstraints NONE =
            new TicketConstraints(List.of(), false, "any", null, false, REPRODUCE, null);

    public TicketConstraints {
        if (!contract.equals(REPRODUCE) && !contract.equals(CHARACTERIZATION)) {
            throw new IllegalArgumentException(
                    "constraints.contract must be reproduce or characterization: " + contract);
        }
    }

    /** True when the contract must pass on the base rather than fail on it. */
    public boolean characterization() {
        return contract.equals(CHARACTERIZATION);
    }

    public static TicketConstraints from(JsonNode ticket) {
        JsonNode c = ticket.path("constraints");
        if (c.isMissingNode() || c.isNull()) {
            return ticket.path("emergency").asBoolean(false)
                    ? new TicketConstraints(List.of(), false, "any", null, true, REPRODUCE, null)
                    : NONE;
        }
        List<String> frozen = new ArrayList<>();
        c.path("frozen_paths").forEach(p -> frozen.add(p.asText()));
        return new TicketConstraints(
                List.copyOf(frozen),
                c.path("frozen_existing_tests").asBoolean(false),
                c.path("api").asText("any"),
                c.path("feature_flag").asText(null),
                ticket.path("emergency").asBoolean(false),
                c.path("contract").asText(REPRODUCE),
                c.path("mutation_score").has("min_change")
                        ? c.path("mutation_score").path("min_change").asInt()
                        : null);
    }

    /** Gateway denials: frozen paths plus, for a refactor, every test file that existed at the base. */
    public List<String> gatewayDenies(List<String> existingTestFiles) {
        List<String> out = new ArrayList<>(frozenPaths);
        if (frozenExistingTests) {
            out.addAll(existingTestFiles);
        }
        return List.copyOf(out);
    }

    /** Violations in the final change: changed files that a frozen rule covers. */
    public List<String> diffViolations(List<String> changedFiles, List<String> existingTestFiles) {
        List<String> v = new ArrayList<>();
        for (String f : changedFiles) {
            for (String g : frozenPaths) {
                if (java.nio.file.FileSystems.getDefault()
                        .getPathMatcher("glob:" + g)
                        .matches(java.nio.file.Path.of(f))) {
                    v.add(f + " is frozen by the ticket (" + g + ")");
                }
            }
            if (frozenExistingTests && existingTestFiles.contains(f)) {
                v.add(f + " is an existing test; this change must keep the PASS_TO_PASS suite unchanged");
            }
        }
        return v;
    }

    /** API policy on a structural diff of two OpenAPI documents (paths -> methods -> response codes). */
    public List<String> apiViolations(JsonNode before, JsonNode after) {
        if (api.equals("any")) {
            return List.of();
        }
        Map<String, Set<String>> b = surface(before);
        Map<String, Set<String>> a = surface(after);
        List<String> v = new ArrayList<>();
        for (var e : b.entrySet()) {
            Set<String> now = a.getOrDefault(e.getKey(), Set.of());
            for (String code : e.getValue()) {
                if (!now.contains(code)) {
                    v.add("removed: " + e.getKey() + " -> " + code + " (breaking; high-impact action #3)");
                }
            }
        }
        if (api.equals("unchanged") && !a.equals(b)) {
            for (var e : a.entrySet()) {
                Set<String> was = b.getOrDefault(e.getKey(), Set.of());
                e.getValue().stream()
                        .filter(code -> !was.contains(code))
                        .forEach(code -> v.add(
                                "added: " + e.getKey() + " -> " + code + " (this ticket requires an unchanged API)"));
            }
        }
        return v;
    }

    /** "METHOD /path" -> response codes. */
    static Map<String, Set<String>> surface(JsonNode openapi) {
        Map<String, Set<String>> out = new TreeMap<>();
        openapi.path("paths")
                .fields()
                .forEachRemaining(p -> p.getValue().fields().forEachRemaining(m -> {
                    String method = m.getKey().toUpperCase(java.util.Locale.ROOT);
                    if (!Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")
                            .contains(method)) {
                        return;
                    }
                    Set<String> codes = new TreeSet<>();
                    m.getValue().path("responses").fieldNames().forEachRemaining(codes::add);
                    out.put(method + " " + p.getKey(), codes);
                }));
        return out;
    }
}
