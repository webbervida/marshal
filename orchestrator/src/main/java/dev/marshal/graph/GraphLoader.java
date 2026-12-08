package dev.marshal.graph;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;

/** Loads a {@link GraphSpec} from YAML. Unknown and repeated fields are errors: a typo must not silently drop a gate. */
public final class GraphLoader {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // a repeated key (e.g. two `deps:`) must not silently drop an edge: the last one would win
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    record NodeDoc(
            String id,
            Stage stage,
            NodeKind kind,
            String role,
            List<String> deps,
            JoinPolicy join,
            Integer maxAttempts,
            Integer maxRework,
            String reworkOf,
            String timeout,
            List<String> reqs,
            String description) {}

    record GraphDoc(String name, Boolean requireAllStages, List<NodeDoc> nodes) {}

    private GraphLoader() {}

    public static GraphSpec load(Path file) {
        try {
            return parse(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static GraphSpec parse(String yaml) {
        GraphDoc doc;
        try {
            doc = YAML.readValue(yaml, GraphDoc.class);
        } catch (IOException e) {
            throw new GraphException("invalid graph YAML: " + e.getMessage());
        }
        if (doc == null
                || doc.nodes() == null
                || doc.name() == null
                || doc.name().isBlank()) {
            throw new GraphException("a graph needs a name and a list of nodes");
        }
        try {
            List<NodeSpec> specs = doc.nodes().stream().map(GraphLoader::toSpec).toList();
            return new GraphSpec(doc.name(), specs, doc.requireAllStages() == null || doc.requireAllStages());
        } catch (GraphException e) {
            throw e;
        } catch (RuntimeException e) { // a missing or out-of-range field: one error type for every invalid graph
            throw new GraphException("invalid graph: " + e);
        }
    }

    static NodeSpec toSpec(NodeDoc d) {
        if (d.id() == null || d.stage() == null || d.kind() == null) {
            throw new GraphException("node needs id, stage and kind: " + d);
        }
        int defaultAttempts = d.kind() == NodeKind.AGENT ? 3 : d.kind() == NodeKind.HUMAN ? 1 : 2;
        return new NodeSpec(
                d.id(),
                d.stage(),
                d.kind(),
                d.role(),
                d.deps() == null ? List.of() : d.deps(),
                d.join() == null ? JoinPolicy.ALL_SUCCEED : d.join(),
                d.maxAttempts() == null ? defaultAttempts : d.maxAttempts(),
                d.maxRework() == null ? 0 : d.maxRework(),
                d.reworkOf(),
                d.timeout() == null ? Duration.ofMinutes(30) : Duration.parse(d.timeout()),
                d.reqs() == null ? Set.of() : Set.copyOf(d.reqs()),
                d.description() == null ? "" : d.description());
    }
}
