package dev.marshal.run;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Shared YAML reading for the CLI. */
public final class LiveExecutorAccess {
    private LiveExecutorAccess() {}

    public static JsonNode yaml(String text) {
        try {
            return LiveExecutor.YAML.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
