package dev.marshal.gateway;

/** A policy decision. {@code ruleId} names the rule that decided (e.g. SEC-03), so denials are auditable. */
public record Verdict(boolean allowed, String ruleId, String reason) {
    public static Verdict allow() {
        return new Verdict(true, "ALLOW", "");
    }

    public static Verdict deny(String ruleId, String reason) {
        return new Verdict(false, ruleId, reason);
    }
}
