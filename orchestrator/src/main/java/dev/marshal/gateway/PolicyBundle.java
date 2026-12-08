package dev.marshal.gateway;

import dev.marshal.util.Hashing;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The active policy as data. Its hash is bound into every signed approval, so approving and then
 * swapping the policy voids the approval (high-impact action #9).
 */
public final class PolicyBundle {

    private PolicyBundle() {}

    public static Map<String, Object> contents() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", "policy.v1");
        m.put("deny_write", PathPolicy.DENY_WRITE);
        m.put("deny_read", PathPolicy.DENY_READ);
        m.put("role_writes", PathPolicy.ROLE_WRITES);
        m.put(
                "role_tools",
                Gateway.ROLE_TOOLS.entrySet().stream()
                        .collect(java.util.stream.Collectors.toMap(
                                Map.Entry::getKey, e -> new java.util.TreeSet<>(e.getValue()))));
        return m;
    }

    public static String hash() {
        return Hashing.canonical(contents());
    }
}
