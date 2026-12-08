package dev.marshal.run;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The SLO file and the shipped alert rules stay consistent (we validate them; we do not run Prometheus). */
class SloRulesTest {

    @Test
    void everyAlertIsWellFormedAndTiedToAnObjective() throws Exception {
        JsonNode slo = LiveExecutor.YAML.readTree(Files.readString(Path.of("../slo/shortlink.slo.yaml")));
        Set<String> objectives = new HashSet<>();
        slo.path("objectives").forEach(o -> objectives.add(o.path("id").asText()));
        JsonNode rules = LiveExecutor.YAML.readTree(Files.readString(Path.of("../slo/burn-rate-rules.yml")));
        int alerts = 0;
        for (JsonNode g : rules.path("groups")) {
            for (JsonNode r : g.path("rules")) {
                assertThat(r.path("expr").asText()).isNotBlank();
                if (r.has("alert")) {
                    alerts++;
                    assertThat(r.path("labels").path("severity").asText()).isIn("page", "ticket");
                    assertThat(objectives).contains(r.path("labels").path("slo").asText());
                    assertThat(r.path("annotations").path("runbook").asText()).startsWith("docs/RUNBOOK.md#");
                }
            }
        }
        assertThat(alerts).isGreaterThanOrEqualTo(3);
    }

    @Test
    void fastBurnThresholdMatchesTheObjective() throws Exception {
        String rules = Files.readString(Path.of("../slo/burn-rate-rules.yml"));
        // 99.95% -> budget 0.0005; 14.4x fast burn and 6x slow burn (SRE workbook multiwindow pattern)
        assertThat(rules).contains("(14.4 * 0.0005)").contains("(6 * 0.0005)").contains("(14.4 * 0.001)");
    }
}
