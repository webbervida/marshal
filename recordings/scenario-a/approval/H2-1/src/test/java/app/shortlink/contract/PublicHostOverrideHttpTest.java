package app.shortlink.contract;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** AC-2 REQ-011 with shortlink.public-host overridden to sho.rt. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "shortlink.public-host=sho.rt")
class PublicHostOverrideHttpTest extends ContractTestBase {

    @Test
    void req011_configuredPublicHostAndSubdomainsAreRefused() {
        String key = newOwnerKey();

        assertProblem(create(key, json("url", "https://sho.rt/abc")), 400);
        assertProblem(create(key, json("url", "https://www.sho.rt/abc")), 400);
        assertNoLinks(key);
    }
}
