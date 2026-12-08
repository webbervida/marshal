package app.shortlink.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.path.json.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ADR 0014: both campaign stats queries reach {@code click} only through the (code, clicked_at) index and drive from
 * {@code link_owner_campaign_idx}; no sequential scan of {@code click}. The (code, clicked_at) index is
 * {@code click_code_time_idx}, restored by the upstream migration V5_1.
 */
@SpringBootTest
class JdbcCampaignStatsQueryPlanTest {

    private static final String LINK_INDEX = "link_owner_campaign_idx";
    private static final String CLICK_INDEX = "click_code_time_idx";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void perLinkQueryUsesBothIndexesAndNoSeqScanOnClick() {
        assertPlan(explain(JdbcCampaignStatsQuery.BY_LINK));
    }

    @Test
    void perDayQueryUsesBothIndexesAndNoSeqScanOnClick() {
        assertPlan(explain(JdbcCampaignStatsQuery.BY_DAY));
    }

    @Test
    void clickIndexIsValidAndCoversCodeAndClickedAt() {
        Map<String, Object> index = jdbc.sql("SELECT i.indisvalid, pg_get_indexdef(i.indexrelid) AS def"
                        + " FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid WHERE c.relname = :name")
                .param("name", CLICK_INDEX)
                .query()
                .singleRow();
        assertThat(index.get("indisvalid")).isEqualTo(true);
        assertThat((String) index.get("def")).contains("ON public.click").contains("(code, clicked_at)");
    }

    // Index (Only) Scan nodes carry both names; a Bitmap Index Scan only carries the index name, so the click index is
    // matched by name alone (index names are unique per schema).
    private static void assertPlan(List<Map<String, Object>> nodes) {
        List<Object> indexes = nodes.stream()
                .map(n -> n.get("Index Name"))
                .filter(Objects::nonNull)
                .toList();
        assertThat(indexes).as("indexes in plan %s", nodes).contains(LINK_INDEX, CLICK_INDEX);
        assertThat(nodes).as("plan %s", nodes).noneSatisfy(n -> {
            assertThat(n.get("Node Type")).isEqualTo("Seq Scan");
            assertThat(n.get("Relation Name")).isEqualTo("click");
        });
    }

    /** All plan nodes of EXPLAIN (FORMAT JSON) for the SQL, planned under SET LOCAL enable_seqscan = off. */
    private List<Map<String, Object>> explain(String sql) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        String json = tx.execute(status -> {
            jdbc.sql("SET LOCAL enable_seqscan = off").update();
            return jdbc.sql("EXPLAIN (FORMAT JSON) " + sql)
                    .param("owner", "plan-owner")
                    .param("campaign", "plan-campaign")
                    .query(String.class)
                    .single();
        });
        List<Map<String, Object>> root =
                JsonPath.from(Objects.requireNonNull(json)).getList("$");
        List<Map<String, Object>> nodes = new ArrayList<>();
        collect(asMap(root.get(0).get("Plan")), nodes);
        return nodes;
    }

    private static void collect(Map<String, Object> node, List<Map<String, Object>> out) {
        out.add(node);
        Object children = node.get("Plans");
        if (children instanceof List<?> list) {
            for (Object child : list) {
                collect(asMap(child), out);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return (Map<String, Object>) o;
    }
}
