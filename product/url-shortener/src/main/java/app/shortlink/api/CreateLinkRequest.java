package app.shortlink.api;

/**
 * Body of POST /api/v1/links. All strings, so that parse errors (e.g. a malformed expiresAt) are the domain's 400s
 * rather than binding errors. An absent campaign and JSON null are the same (null).
 */
public record CreateLinkRequest(String url, String alias, String expiresAt, String campaign) {}
