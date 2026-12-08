package dev.marshal.approvals;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code marshal approve}: sign and submit an approval of a pending request. */
@Command(
        name = "approve",
        mixinStandardHelpOptions = true,
        description = "Sign and record approval of a pending high-impact action.")
public final class ApproveCommand extends DecisionCommand {

    @Option(names = "--reason", defaultValue = "", description = "optional note, covered by the signature")
    String reason;

    @Override
    Decision decision() {
        return Decision.APPROVE;
    }

    @Override
    String reason() {
        return reason;
    }
}
