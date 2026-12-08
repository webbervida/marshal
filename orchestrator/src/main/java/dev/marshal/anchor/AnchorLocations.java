package dev.marshal.anchor;

import java.nio.file.Path;
import picocli.CommandLine.Option;

/** Where anchors live on this host; shared by {@code marshal anchor} and {@code marshal verify}. */
final class AnchorLocations {

    @Option(
            names = "--runs-dir",
            defaultValue = "${env:MARSHAL_RUNS_DIR:-runs}",
            description = "runs directory (default: env MARSHAL_RUNS_DIR or ./runs)")
    Path runsDir;

    @Option(names = "--git-repo", description = "anchor git repository (default: <runs-dir>/anchors.git)")
    Path gitRepo;

    @Option(names = "--tsa-dir", description = "TSA anchor files (default: <runs-dir>/anchors-tsa)")
    Path tsaDir;

    @Option(
            names = "--tsa-ca",
            defaultValue = "${env:MARSHAL_TSA_CA}",
            description = "PEM CA chain of the TSA (default: env MARSHAL_TSA_CA)")
    Path tsaCa;

    GitAnchorRepo git() {
        return new GitAnchorRepo(gitRepo != null ? gitRepo : runsDir.resolve("anchors.git"), TagPublisher.LOCAL_ONLY);
    }

    TsaStore tsa() {
        return new TsaStore(tsaDir != null ? tsaDir : runsDir.resolve("anchors-tsa"));
    }
}
