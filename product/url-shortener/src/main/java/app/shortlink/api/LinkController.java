package app.shortlink.api;

import app.shortlink.domain.CreateLinkCommand;
import app.shortlink.domain.CreateLinkResult;
import app.shortlink.domain.Link;
import app.shortlink.domain.LinkService;
import app.shortlink.security.CurrentOwner;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Owner API: create, list, read and disable the caller's links. All routes require X-Api-Key. */
@RestController
@RequestMapping("/api/v1/links")
public class LinkController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final LinkService linkService;

    public LinkController(LinkService linkService) {
        this.linkService = linkService;
    }

    @PostMapping
    public ResponseEntity<LinkResponse> create(
            @RequestBody CreateLinkRequest request,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey) {
        CreateLinkResult result = linkService.create(
                CurrentOwner.require(),
                new CreateLinkCommand(request.url(), request.alias(), request.expiresAt(), request.campaign()),
                idempotencyKey);
        Link link = result.link();
        LinkResponse body = LinkResponse.from(link);
        if (!result.created()) {
            return ResponseEntity.ok(body);
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/api/v1/links/" + link.code()))
                .body(body);
    }

    @GetMapping
    public LinkListResponse list() {
        return new LinkListResponse(linkService.list(CurrentOwner.require()).stream()
                .map(LinkDetailsResponse::from)
                .toList());
    }

    @GetMapping("/{code}")
    public LinkDetailsResponse get(@PathVariable String code) {
        return LinkDetailsResponse.from(linkService.get(CurrentOwner.require(), code));
    }

    @DeleteMapping("/{code}")
    public ResponseEntity<Void> disable(@PathVariable String code) {
        linkService.disable(CurrentOwner.require(), code);
        return ResponseEntity.noContent().build();
    }
}
