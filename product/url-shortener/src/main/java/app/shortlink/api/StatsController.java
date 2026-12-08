package app.shortlink.api;

import app.shortlink.domain.LinkService;
import app.shortlink.security.CurrentOwner;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Owner-only click statistics. Requires X-Api-Key (401 before any 404/403). */
@RestController
public class StatsController {

    private final LinkService linkService;

    public StatsController(LinkService linkService) {
        this.linkService = linkService;
    }

    @GetMapping("/api/v1/links/{code}/stats")
    public StatsResponse stats(@PathVariable String code) {
        return StatsResponse.from(linkService.stats(CurrentOwner.require(), code));
    }
}
