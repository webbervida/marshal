package dev.marshal.sandbox;

import java.time.Duration;
import java.util.List;

/**
 * Where agent-requested work executes. Implementations never invoke a shell with agent-supplied
 * text: arguments are passed as an argv list, and only the gateway composes commands.
 */
public interface Sandbox {

    /** Working tree root inside the sandbox, e.g. {@code /workspace}. */
    String root();

    ExecResult exec(List<String> argv, byte[] stdin, Duration timeout);

    /** Like exec, for large output (test reports, patches); implementations may lift the text cap. */
    default ExecResult execBytes(List<String> argv, Duration timeout) {
        return exec(argv, timeout);
    }

    default ExecResult exec(List<String> argv, Duration timeout) {
        return exec(argv, new byte[0], timeout);
    }
}
