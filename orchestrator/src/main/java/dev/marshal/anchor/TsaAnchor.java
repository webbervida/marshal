package dev.marshal.anchor;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/**
 * An RFC 3161 timestamp over the SHA-256 of {@link AnchorStatement#canonicalBytes()}: the DER
 * query sent ({@code tsq}) and the DER response received ({@code tsr}).
 *
 * @param genTime the TSA's genTime, as read from {@code tsr}
 */
@SuppressWarnings("ArrayRecordComponent") // arrays are payload bytes; record equality is never used
public record TsaAnchor(byte[] tsq, byte[] tsr, URI tsaUrl, Instant genTime, AnchorStatement statement)
        implements Anchor {

    public TsaAnchor {
        tsq = Objects.requireNonNull(tsq, "tsq").clone();
        tsr = Objects.requireNonNull(tsr, "tsr").clone();
        Objects.requireNonNull(tsaUrl, "tsaUrl");
        Objects.requireNonNull(genTime, "genTime");
        Objects.requireNonNull(statement, "statement");
    }

    @Override
    public byte[] tsq() {
        return tsq.clone();
    }

    @Override
    public byte[] tsr() {
        return tsr.clone();
    }

    @Override
    public String kind() {
        return "tsa";
    }
}
