package app.shortlink.api;

import app.shortlink.domain.Link;
import app.shortlink.domain.LinkService;
import java.net.URI;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LinkController {
    private final LinkService links;

    public LinkController(LinkService links) {
        this.links = links;
    }

    public record CreateLink(String url, String alias) {}

    public record LinkView(String code, String url) {}

    @PostMapping("/api/v1/links")
    public ResponseEntity<LinkView> create(@RequestBody CreateLink req, Principal owner) {
        Link l = links.create(owner.getName(), req.url(), req.alias());
        return ResponseEntity.status(HttpStatus.CREATED).body(new LinkView(l.code(), l.targetUrl()));
    }

    @GetMapping("/{code:[A-Za-z0-9_-]{1,32}}")
    public ResponseEntity<Void> redirect(@PathVariable String code) {
        return links.resolve(code)
                .map(l -> ResponseEntity.status(HttpStatus.FOUND).location(URI.create(l.targetUrl())).<Void>build())
                .orElseThrow(() -> new NotFoundException("no link with code " + code));
    }
}
