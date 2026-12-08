package dev.marshal.anchor;

import java.nio.file.Path;
import java.util.Objects;

/**
 * An SSH-signed annotated tag {@code marshal/<runId>/<seq>} whose message is the statement.
 *
 * @param tagObjectId the id of the signed tag object (what {@code refs/tags/<tagName>} points to)
 */
public record GitTagAnchor(Path repo, String tagName, String tagObjectId, AnchorStatement statement) implements Anchor {

    public GitTagAnchor {
        Objects.requireNonNull(repo, "repo");
        Objects.requireNonNull(tagName, "tagName");
        Objects.requireNonNull(tagObjectId, "tagObjectId");
        Objects.requireNonNull(statement, "statement");
    }

    /** The tag name that anchors {@code statement}. */
    static String tagNameFor(AnchorStatement statement) {
        return "marshal/" + statement.runId() + "/" + statement.seq();
    }

    @Override
    public String kind() {
        return "git";
    }
}
