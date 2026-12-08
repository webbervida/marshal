package app.shortlink.contract;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * AC-7 stats: REQ-032..REQ-035.
 *
 * <p>All clicks come from the test client, so they share one IP. Clicks on several distinct days cannot be produced
 * over HTTP without controlling the Clock; ordering is checked on whatever days the clicks fall on.
 */
class StatsHttpTest extends ContractTestBase {

    @Test
    void req032_statsHaveAllFieldsAndConsistentCounts() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/stats");

        follow(code, null, ClickCaptureHttpTest.BROWSER_UA).then().statusCode(302);
        follow(code, null, ClickCaptureHttpTest.BOT_UA).then().statusCode(302);
        follow(code, null, ClickCaptureHttpTest.OTHER_UA).then().statusCode(302);
        awaitTotalClicks(key, code, 3);

        Response r = stats(key, code);
        r.then().statusCode(200).header("Content-Type", startsWith("application/json"));
        Map<String, Object> body = root(r);
        assertTrue(body.keySet()
                .containsAll(Set.of(
                        "code", "totalClicks", "clicksByDay", "topReferrers", "userAgents", "uniqueVisitorsByDay")));
        JsonPath jp = r.jsonPath();
        assertEquals(code, jp.get("code"));
        assertEquals(3L, asLong(jp.get("totalClicks")));
        long agents = asLong(jp.get("userAgents.browser"))
                + asLong(jp.get("userAgents.bot"))
                + asLong(jp.get("userAgents.other"));
        assertEquals(3L, agents);
    }

    @Test
    void req032_sameIpSameDayIsOneVisitor() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/visitors");

        follow(code).then().statusCode(302);
        follow(code).then().statusCode(302);

        JsonPath stats = awaitTotalClicks(key, code, 2);
        List<Map<String, Object>> days = stats.getList("uniqueVisitorsByDay");
        assertTrue(!days.isEmpty(), "uniqueVisitorsByDay must not be empty");
        for (Map<String, Object> day : days) {
            assertEquals(1L, asLong(day.get("visitors")), () -> "visitors on " + day);
        }
    }

    @Test
    void req032_perDayArraysAscendingWithOnlyDaysWithClicks() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/days");

        for (int i = 0; i < 3; i++) {
            follow(code).then().statusCode(302);
        }

        JsonPath stats = awaitTotalClicks(key, code, 3);
        List<Map<String, Object>> clicksByDay = stats.getList("clicksByDay");
        List<Map<String, Object>> visitorsByDay = stats.getList("uniqueVisitorsByDay");
        assertAscendingNonEmptyDays(clicksByDay, "clicks");
        assertAscendingNonEmptyDays(visitorsByDay, "visitors");
        long sum = 0;
        for (Map<String, Object> day : clicksByDay) {
            sum += asLong(day.get("clicks"));
        }
        assertEquals(3L, sum, "clicksByDay sums to totalClicks");
    }

    @Test
    void req032_linkWithoutClicksHasEmptyStats() {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/no-clicks");

        Response r = stats(key, code);

        r.then().statusCode(200);
        JsonPath jp = r.jsonPath();
        assertEquals(code, jp.get("code"));
        assertEquals(0L, asLong(jp.get("totalClicks")));
        assertEquals(List.of(), jp.getList("clicksByDay"));
        assertEquals(List.of(), jp.getList("topReferrers"));
        assertEquals(List.of(), jp.getList("uniqueVisitorsByDay"));
        assertEquals(0L, asLong(jp.get("userAgents.browser")));
        assertEquals(0L, asLong(jp.get("userAgents.bot")));
        assertEquals(0L, asLong(jp.get("userAgents.other")));
    }

    @Test
    void req033_topReferrersHasAtMostFiveByClicksDescending() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/referrers");

        int total = 0;
        for (int host = 1; host <= 6; host++) {
            int clicks = 7 - host; // ref1: 6 clicks ... ref6: 1 click
            for (int i = 0; i < clicks; i++) {
                follow(code, "https://ref" + host + ".example.org/page", null)
                        .then()
                        .statusCode(302);
                total++;
            }
        }
        follow(code).then().statusCode(302);
        total++;

        JsonPath stats = awaitTotalClicks(key, code, total);
        List<String> hosts = stats.getList("topReferrers.host");
        assertEquals(
                List.of(
                        "ref1.example.org",
                        "ref2.example.org",
                        "ref3.example.org",
                        "ref4.example.org",
                        "ref5.example.org"),
                hosts);
        List<Map<String, Object>> referrers = stats.getList("topReferrers");
        for (int i = 0; i < referrers.size(); i++) {
            assertEquals((long) (6 - i), asLong(referrers.get(i).get("clicks")));
        }
    }

    @Test
    void req033_clickWithoutRefererCountsOnlyInTotal() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/no-referer");

        follow(code, "https://only.example.net/x", null).then().statusCode(302);
        follow(code).then().statusCode(302);
        follow(code).then().statusCode(302);

        JsonPath stats = awaitTotalClicks(key, code, 3);
        List<Map<String, Object>> referrers = stats.getList("topReferrers");
        assertEquals(1, referrers.size(), () -> "topReferrers: " + referrers);
        assertEquals("only.example.net", referrers.get(0).get("host"));
        assertEquals(1L, asLong(referrers.get(0).get("clicks")));
    }

    @Test
    void req034_datesAreUtcIsoDatesOfTheClick() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/dates");

        LocalDate before = LocalDate.now(ZoneOffset.UTC);
        follow(code).then().statusCode(302);
        LocalDate after = LocalDate.now(ZoneOffset.UTC);

        JsonPath stats = awaitTotalClicks(key, code, 1);
        List<String> dates = new ArrayList<>(stats.<String>getList("clicksByDay.date"));
        dates.addAll(stats.getList("uniqueVisitorsByDay.date"));
        assertEquals(2, dates.size(), () -> "dates: " + dates);
        for (String date : dates) {
            assertTrue(date.matches("^\\d{4}-\\d{2}-\\d{2}$"), () -> "date format: " + date);
            LocalDate d = LocalDate.parse(date);
            assertTrue(d.equals(before) || d.equals(after), () -> "not the UTC date of the click: " + date);
        }
    }

    @Test
    void req035_clickAppearsInStatsWithinFiveSeconds() throws InterruptedException {
        String key = newOwnerKey();
        String code = createLink(key, "https://example.com/fast");
        stats(key, code).then().statusCode(200);

        follow(code).then().statusCode(302);

        awaitTotalClicks(key, code, 1);
    }

    private static void assertAscendingNonEmptyDays(List<Map<String, Object>> days, String countField) {
        assertTrue(!days.isEmpty(), "per-day array must not be empty after clicks");
        LocalDate previous = null;
        for (Map<String, Object> day : days) {
            LocalDate date = LocalDate.parse((String) day.get("date"));
            if (previous != null) {
                assertTrue(date.isAfter(previous), () -> "not strictly ascending: " + days);
            }
            assertTrue(asLong(day.get(countField)) >= 1, () -> "day without clicks listed: " + day);
            previous = date;
        }
    }
}
