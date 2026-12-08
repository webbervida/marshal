package dev.marshal.anchor;

import dev.marshal.store.Event;
import dev.marshal.store.EventLog;
import dev.marshal.store.NewEvent;
import dev.marshal.store.VerifyReport;
import java.util.List;
import java.util.Optional;

/** Delegates everything but reports every chain as broken at seq 1. */
record BrokenLog(EventLog delegate) implements EventLog {
    @Override
    public Event append(NewEvent event) {
        return delegate.append(event);
    }

    @Override
    public List<Event> read(String runId) {
        return delegate.read(runId);
    }

    @Override
    public List<Event> readAfter(String runId, long afterSeq) {
        return delegate.readAfter(runId, afterSeq);
    }

    @Override
    public List<String> runs() {
        return delegate.runs();
    }

    @Override
    public Optional<Event> head(String runId) {
        return delegate.head(runId);
    }

    @Override
    public VerifyReport verify(String runId) {
        return new VerifyReport.Broken(runId, 0, 1, VerifyReport.Reason.HASH_MISMATCH, "simulated");
    }

    @Override
    public String putBlob(byte[] bytes) {
        return delegate.putBlob(bytes);
    }

    @Override
    public Optional<byte[]> getBlob(String sha256) {
        return delegate.getBlob(sha256);
    }
}
