package dev.marshal.approvals;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code marshal reject}: sign and submit a rejection of a pending request; a reason is mandatory. */
@Command(
        name = "reject",
        mixinStandardHelpOptions = true,
        description = "Sign and record rejection of a pending high-impact action.")
public final class RejectCommand extends DecisionCommand {

    @Option(names = "--reason", required = true, description = "why; covered by the signature")
    String reason;

    @Override
    Decision decision() {
        return Decision.REJECT;
    }

    @Override
    String reason() {
        return reason;
    }
}
