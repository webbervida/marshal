package dev.marshal.testing;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/** Skips a test, with a clear message, when an external tool it drives is not installed. */
public final class HostTools {
    private HostTools() {}

    public static void assumeInstalled(String... tools) {
        String path = System.getenv().getOrDefault("PATH", "");
        for (String tool : tools) {
            boolean found = false;
            for (String dir : path.split(File.pathSeparator)) {
                found |= !dir.isEmpty() && Files.isExecutable(Path.of(dir, tool));
            }
            assumeTrue(found, tool + " is not on PATH; this test needs the real tool and is skipped");
        }
    }
}
