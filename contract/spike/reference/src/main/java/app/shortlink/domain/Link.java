package app.shortlink.domain;

import java.time.Instant;

public record Link(String code, String owner, String targetUrl, Instant createdAt) {}
