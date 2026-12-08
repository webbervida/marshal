package dev.marshal.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;

/** Entry point: {@code marshal <command>}. */
@Command(
        name = "marshal",
        mixinStandardHelpOptions = true,
        version = "marshal 0.1.0",
        description = "Deterministic orchestrator for supervised agentic SDLC runs.",
        subcommands = {
            GatewayCommand.class,
            RunCommand.class,
            dev.marshal.chaos.ChaosCommand.class,
            dev.marshal.demo.DemoCommand.class,
            dev.marshal.demo.ExportCommand.class,
            dev.marshal.demo.GoldenCommand.class,
            dev.marshal.lineage.LineageCommand.class,
            ControlCommands.Stop.class,
            ControlCommands.Resume.class,
            ControlCommands.Resolve.class,
            ControlCommands.Status.class,
            ControlCommands.Await.class,
            ControlCommands.External.class,
            AmendContractCommand.class,
            dev.marshal.approvals.ApproveCommand.class,
            dev.marshal.approvals.RejectCommand.class,
            dev.marshal.anchor.AnchorCommand.class,
            dev.marshal.anchor.VerifyCommand.class,
            dev.marshal.metrics.MetricsCommand.class,
            dev.marshal.evidence.EvidenceCommand.class
        })
public final class Main implements Runnable {

    public static void main(String[] args) {
        System.exit(new CommandLine(new Main()).execute(args));
    }

    @Override
    public void run() {
        new CommandLine(this).usage(System.err);
    }
}
