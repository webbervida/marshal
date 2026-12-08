package app.shortlink.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * URL-303 with shortlink.features.campaigns=true: REQ-001..REQ-005, REQ-009 and REQ-010 (flag-on parts).
 *
 * <p>Not observable over HTTP here, left to other gates: REQ-009 "api/openapi.yaml diff only adds" and "existing
 * test suite passes"; REQ-010 "StatsConsumerContractTest passes (flag off and on)" and "no file under
 * src/test/java/app/shortlink/consumer/** is modified". The tests below pin the observable part: the per-link stats
 * fields the consumer reads stay present for a tagged link with the flag on. Clicks on several distinct UTC days
 * cannot be produced over HTTP without controlling the Clock.
 */
@TestPropertySource(properties = "shortlink.features.campaigns=true")
class CampaignsFlagOnHttpTest extends CampaignContractSupport {

    // ---------------------------------------------------------------- REQ-001 accept optional campaign

    @Test
    void req001_createWithCampaignReturns201AndEchoesIt() {
        String key = newOwnerKey();
        Response r = create(key, json("url", "https://example.com/c1", "campaign", "spring_sale-2027"));
        assertEquals(201, r.statusCode(), () -> "body was: " + r.asString());
        assertEquals("spring_sale-2027", r.path("campaign"));
    }

    @Test
    void req001_campaignOfOneAndSixtyFourCharsIsAccepted() {
        String key = newOwnerKey();
        createInCampaign(key, "https://example.com/c-one", "a");
        String sixtyFour = uniqueAliasOfLength(64);
        assertEquals(64, sixtyFour.length());
        createInCampaign(key, "https://example.com/c-64", sixtyFour);
    }

    @Test
    void req001_createWithoutCampaignStillReturns201() {
        String key = newOwnerKey();
        Response r = create(key, json("url", "https://example.com/no-campaign"));
        r.then().statusCode(201);
        assertFalse(root(r).containsKey("campaign"), () -> "unexpected campaign in " + r.asString());
        // flag on is otherwise observable: a tagged create on the same context is accepted too
        createInCampaign(key, "https://example.com/tagged", uniqueCampaign());
    }

    // ---------------------------------------------------------------- REQ-002 invalid campaign -> 400

    @Test
    void req002_emptyCampaignIs400Problem() {
        String key = newOwnerKey();
        assertProblem(create(key, json("url", "https://example.com/e", "campaign", "")), 400);
        assertNoLinks(key);
        // and a valid one is accepted on the same context (flag is on)
        createInCampaign(key, "https://example.com/ok", uniqueCampaign());
    }

    @Test
    void req002_sixtyFiveCharCampaignIs400() {
        String key = newOwnerKey();
        String tooLong = uniqueAliasOfLength(65);
        assertProblem(create(key, json("url", "https://example.com/long", "campaign", tooLong)), 400);
        assertNoLinks(key);
        createInCampaign(key, "https://example.com/ok", tooLong.substring(0, 64));
    }

    @Test
    void req002_disallowedCharactersAre400() {
        String key = newOwnerKey();
        for (String bad : List.of("a b", "a.b", "é", "a/b", "a+b")) {
            assertProblem(create(key, json("url", "https://example.com/bad", "campaign", bad)), 400);
        }
        assertNoLinks(key);
        createInCampaign(key, "https://example.com/ok", uniqueCampaign());
    }

    // ---------------------------------------------------------------- REQ-003 campaign on reads

    @Test
    void req003_getLinkReturnsCampaign() {
        String key = newOwnerKey();
        String campaign = uniqueCampaign();
        String code = createInCampaign(key, "https://example.com/read", campaign);

        Response r = getLink(key, code);
        r.then().statusCode(200);
        assertEquals(campaign, r.path("campaign"));
        assertEquals(code, r.path("code"));
    }

    @Test
    void req003_listItemCarriesCampaign() {
        String key = newOwnerKey();
        String campaign = uniqueCampaign();
        String code = createInCampaign(key, "https://example.com/list", campaign);

        assertEquals(campaign, listItem(key, code).get("campaign"));
    }

    @Test
    void req003_idempotentReplayReturnsSameCampaign() {
        String key = newOwnerKey();
        String campaign = uniqueCampaign();
        String idem = newIdempotencyKey();
        String body = json("url", "https://example.com/idem", "campaign", campaign);

        Response first = createIdempotent(key, idem, body);
        assertEquals(201, first.statusCode(), () -> "body was: " + first.asString());
        assertEquals(campaign, first.path("campaign"));

        Response replay = createIdempotent(key, idem, body);
        assertEquals(200, replay.statusCode(), () -> "body was: " + replay.asString());
        assertEquals((String) first.path("code"), replay.path("code"));
        assertEquals(campaign, replay.path("campaign"));
    }

    @Test
    void req003_untaggedLinkHasNoCampaignPropertyOnReads() {
        String key = newOwnerKey();
        String tagged = createInCampaign(key, "https://example.com/tagged", uniqueCampaign());
        String untagged = createLink(key, "https://example.com/untagged");

        Response get = getLink(key, untagged);
        get.then().statusCode(200);
        assertFalse(root(get).containsKey("campaign"), () -> "campaign must be omitted: " + get.asString());

        Map<String, Object> item = listItem(key, untagged);
        assertFalse(item.containsKey("campaign"), () -> "campaign must be omitted: " + item);
        assertTrue(listItem(key, tagged).containsKey("campaign"));
    }

    @Test
    void req003_explicitNullCampaignIsNoCampaign() {
        String key = newOwnerKey();
        Response r = create(key, json("url", "https://example.com/null", "campaign", null));
        r.then().statusCode(201);
        String code = r.path("code");
        assertFalse(root(getLink(key, code)).containsKey("campaign"));
        createInCampaign(key, "https://example.com/ok", uniqueCampaign());
    }

    @Test
    void req003_campaignCaseIsPreserved() {
        String key = newOwnerKey();
        String campaign = "Spring" + uniqueCampaign() + "MiXeD";
        String code = createInCampaign(key, "https://example.com/case", campaign);

        assertEquals(campaign, getLink(key, code).path("campaign"));
        assertEquals(campaign, listItem(key, code).get("campaign"));
    }

    // ---------------------------------------------------------------- REQ-004 campaign stats

    @Test
    void req004_campaignStatsAggregateOwnLinksOnly() throws InterruptedException {
        String ownerA = newOwnerKey();
        String ownerB = newOwnerKey();
        String campaign = uniqueCampaign();
        String other = uniqueCampaign();
        String prefix = uniqueAlias("L");
        String codeA1 = createAliasInCampaign(ownerA, prefix + "a", "https://example.com/a1", campaign);
        String codeA2 = createAliasInCampaign(ownerA, prefix + "b", "https://example.com/a2", campaign);
        String untagged = createLink(ownerA, "https://example.com/untagged");
        String otherCampaign = createInCampaign(ownerA, "https://example.com/other", other);
        String codeB = createInCampaign(ownerB, "https://example.com/b", campaign);

        click(ownerA, codeA1, 3);
        click(ownerA, codeA2, 2);
        click(ownerA, untagged, 1);
        click(ownerA, otherCampaign, 1);
        click(ownerB, codeB, 4);

        Response r = awaitCampaignTotal(ownerA, campaign, 5);
        assertTrue(r.header("Content-Type").startsWith("application/json"), r.header("Content-Type"));
        JsonPath jp = r.jsonPath();
        assertTrue(root(r).keySet().containsAll(Set.of("totalClicks", "clicksByDay", "links")));
        assertEquals(5L, asLong(jp.get("totalClicks")));

        List<Map<String, Object>> links = jp.getList("links");
        assertEquals(2, links.size(), () -> "links: " + links);
        assertEquals(codeA1, links.get(0).get("code"));
        assertEquals(3L, asLong(links.get(0).get("totalClicks")));
        assertEquals(codeA2, links.get(1).get("code"));
        assertEquals(2L, asLong(links.get(1).get("totalClicks")));
    }

    @Test
    void req004_clicksByDayHasUtcDatesAndSumsToTotal() throws InterruptedException {
        String key = newOwnerKey();
        String campaign = uniqueCampaign();
        String c1 = createInCampaign(key, "https://example.com/d1", campaign);
        String c2 = createInCampaign(key, "https://example.com/d2", campaign);
        click(key, c1, 2);
        click(key, c2, 1);

        JsonPath jp = awaitCampaignTotal(key, campaign, 3).jsonPath();
        List<Map<String, Object>> days = jp.getList("clicksByDay");
        assertFalse(days.isEmpty(), "clicksByDay must not be empty after clicks");
        long sum = 0;
        for (Map<String, Object> day : days) {
            String date = (String) day.get("date");
            assertTrue(date != null && date.matches("^\\d{4}-\\d{2}-\\d{2}$"), () -> "date: " + day);
            assertTrue(asLong(day.get("clicks")) >= 1, () -> "day without clicks: " + day);
            sum += asLong(day.get("clicks"));
        }
        assertEquals(3L, sum, "clicksByDay sums to totalClicks");
    }

    @Test
    void req004_otherOwnersLinksInSameCampaignAreInvisible() throws InterruptedException {
        String ownerA = newOwnerKey();
        String ownerB = newOwnerKey();
        String campaign = uniqueCampaign();
        String codeA = createInCampaign(ownerA, "https://example.com/a", campaign);
        String codeB = createInCampaign(ownerB, "https://example.com/b", campaign);
        click(ownerB, codeB, 2);
        click(ownerA, codeA, 1);

        JsonPath a = awaitCampaignTotal(ownerA, campaign, 1).jsonPath();
        assertEquals(List.of(codeA), a.getList("links.code"));
        assertEquals(1L, asLong(a.get("totalClicks")));

        JsonPath b = awaitCampaignTotal(ownerB, campaign, 2).jsonPath();
        assertEquals(List.of(codeB), b.getList("links.code"));
    }

    @Test
    void req004_campaignMatchIsCaseSensitive() throws InterruptedException {
        String key = newOwnerKey();
        String base = uniqueCampaign();
        String upper = "S" + base;
        String lower = "s" + base;
        String codeUpper = createInCampaign(key, "https://example.com/upper", upper);
        String codeLower = createInCampaign(key, "https://example.com/lower", lower);
        click(key, codeUpper, 1);
        click(key, codeLower, 2);

        JsonPath jp = awaitCampaignTotal(key, upper, 1).jsonPath();
        assertEquals(List.of(codeUpper), jp.getList("links.code"));
        assertEquals(1L, asLong(jp.get("totalClicks")));
    }

    @Test
    void req004_linkWithoutClicksIsListedWithZero() {
        String key = newOwnerKey();
        String campaign = uniqueCampaign();
        String code = createInCampaign(key, "https://example.com/zero", campaign);

        Response r = campaignStats(key, campaign);
        assertEquals(200, r.statusCode(), () -> "body was: " + r.asString());
        JsonPath jp = r.jsonPath();
        assertEquals(0L, asLong(jp.get("totalClicks")));
        assertEquals(List.of(), jp.getList("clicksByDay"));
        List<Map<String, Object>> links = jp.getList("links");
        assertEquals(1, links.size(), () -> "links: " + links);
        assertEquals(code, links.get(0).get("code"));
        assertEquals(0L, asLong(links.get(0).get("totalClicks")));
    }

    // ---------------------------------------------------------------- REQ-005 owner-only, key required

    @Test
    void req005_campaignStatsWithoutKeyIs401() {
        String campaign = uniqueCampaign();
        assertProblem(campaignStatsWithoutKey(campaign), 401);
    }

    @Test
    void req005_campaignStatsWithUnknownKeyIs401() {
        String campaign = uniqueCampaign();
        assertProblem(campaignStats("unknown-" + RUN + "-key", campaign), 401);
    }

    @Test
    void req005_unusedCampaignIs200WithZerosAndEmptyLists() {
        String key = newOwnerKey();
        Response r = campaignStats(key, uniqueCampaign());
        assertEquals(200, r.statusCode(), () -> "body was: " + r.asString());
        JsonPath jp = r.jsonPath();
        assertEquals(0L, asLong(jp.get("totalClicks")));
        assertEquals(List.of(), jp.getList("clicksByDay"));
        assertEquals(List.of(), jp.getList("links"));
    }

    @Test
    void req005_campaignUsedOnlyByOtherOwnerIs200Empty() throws InterruptedException {
        String owner = newOwnerKey();
        String other = newOwnerKey();
        String campaign = uniqueCampaign();
        String code = createInCampaign(other, "https://example.com/theirs", campaign);
        click(other, code, 1);
        awaitCampaignTotal(other, campaign, 1);

        Response r = campaignStats(owner, campaign);
        assertEquals(200, r.statusCode(), () -> "never 403/404; body was: " + r.asString());
        JsonPath jp = r.jsonPath();
        assertEquals(0L, asLong(jp.get("totalClicks")));
        assertEquals(List.of(), jp.getList("clicksByDay"));
        assertEquals(List.of(), jp.getList("links"));
    }

    @Test
    void req005_invalidPathCampaignIs400Problem() {
        String key = newOwnerKey();
        assertProblem(campaignStats(key, uniqueAliasOfLength(65)), 400);
        assertProblem(campaignStats(key, "a.b"), 400);
        // a valid name on the same key answers 200
        campaignStats(key, uniqueCampaign()).then().statusCode(200);
    }

    // ---------------------------------------------------------------- REQ-009 / REQ-010 additive (flag on)

    @Test
    void req009_flagOnUntaggedPayloadsKeepExistingFieldsOnly() {
        String key = newOwnerKey();
        Response created = create(key, json("url", "https://example.com/plain"));
        created.then().statusCode(201);
        assertEquals(Set.of("code", "url", "expiresAt"), root(created).keySet());
        String code = created.path("code");

        assertEquals(
                Set.of("code", "url", "expiresAt", "disabled"),
                root(getLink(key, code)).keySet());
        assertEquals(
                Set.of("code", "url", "expiresAt", "disabled"),
                listItem(key, code).keySet());

        // the tagged variant only adds the campaign property
        String tagged = createInCampaign(key, "https://example.com/tagged", uniqueCampaign());
        assertEquals(
                Set.of("code", "url", "expiresAt", "disabled", "campaign"),
                root(getLink(key, tagged)).keySet());
    }

    @Test
    void req010_perLinkStatsOfTaggedLinkKeepConsumerFields() {
        String key = newOwnerKey();
        String code = createInCampaign(key, "https://dashboards.example.com/tagged", uniqueCampaign());

        Response r = stats(key, code);
        r.then().statusCode(200);
        Map<String, Object> body = root(r);
        for (String field :
                List.of("code", "totalClicks", "clicksByDay", "topReferrers", "userAgents", "uniqueVisitorsByDay")) {
            assertTrue(body.containsKey(field) && body.get(field) != null, () -> "missing " + field + " in " + body);
        }
        assertEquals(code, body.get("code"));
    }
}
