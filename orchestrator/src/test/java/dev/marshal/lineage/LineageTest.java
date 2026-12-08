package dev.marshal.lineage;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.marshal.store.InMemoryEventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.util.Json;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LineageTest {

    static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    @Test
    void tracesARequirementFromTicketToApproval() throws Exception {
        var log = new InMemoryEventLog();
        log.append(NewEvent.of(
                        "r",
                        "executor",
                        "engine.NodeSucceeded",
                        Json.tree(Map.of(
                                "node",
                                "I2",
                                "attempt",
                                2,
                                "outputs",
                                Map.of("commit", "abc123", "patch", "p0123456789ab"))))
                .withNode("I2")
                .withAttempt(2));
        log.append(NewEvent.of(
                        "r",
                        "gate",
                        "gate.acceptance",
                        Json.tree(Map.of(
                                "contract_executed",
                                        List.of(
                                                "app.shortlink.contract.RedirectContractTest#req007_expiredIs410",
                                                "app.shortlink.contract.RedirectContractTest#req008_other"),
                                "contract_failed", List.of())))
                .withNode("T1")
                .withAttempt(1));
        log.append(NewEvent.of(
                "r",
                "human:will",
                "approval.granted",
                Json.tree(Map.of(
                        "request_id",
                        "apr-1",
                        "principal",
                        "will@example.invalid",
                        "role",
                        "HUMAN",
                        "profile",
                        "normal"))));
        var spec = YAML.readTree("reqs: [{id: REQ-007, text: expired links answer 410, source: [AC-4]}]");
        var tasks = YAML.readTree("tasks: [{id: I2, title: redirects, reqs: [REQ-007]}]");
        var lock =
                Json.MAPPER.readTree("{\"tests\":[\"app.shortlink.contract.RedirectContractTest#req007_expiredIs410\","
                        + "\"app.shortlink.contract.RedirectContractTest#req008_other\"]}");

        var links = Lineage.forReq("REQ-007", log.read("r"), spec, tasks, lock);
        assertThat(links)
                .extracting(Lineage.Link::kind)
                .containsExactly("ticket", "req", "task", "commit", "test", "gate", "approval");
        assertThat(links.get(4).id()).endsWith("req007_expiredIs410");
        assertThat(links.get(5).detail()).isEqualTo("1 ran, 0 failed");
        assertThat(links.get(6).detail()).contains("HUMAN");
    }

    @Test
    void unknownRequirementSaysSo() throws Exception {
        var links = Lineage.forReq(
                "REQ-999",
                List.of(),
                YAML.readTree("reqs: []"),
                YAML.readTree("tasks: []"),
                Json.MAPPER.readTree("{}"));
        assertThat(links).singleElement().extracting(Lineage.Link::detail).isEqualTo("NOT IN SPEC");
    }
}
