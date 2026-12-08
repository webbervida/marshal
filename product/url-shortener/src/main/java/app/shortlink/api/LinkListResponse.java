package app.shortlink.api;

import java.util.List;

/** {links: [...]} for GET /api/v1/links. */
public record LinkListResponse(List<LinkDetailsResponse> links) {
    public LinkListResponse {
        links = List.copyOf(links);
    }
}
