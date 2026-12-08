package dev.marshal.gateway;

import java.util.Map;

/** Where the gateway records every call and verdict. Backed by the event log in real runs. */
@FunctionalInterface
public interface AuditSink {
    void record(String type, Map<String, Object> payload);
}
