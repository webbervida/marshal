package dev.marshal.store;

import java.time.Clock;

class InMemoryEventLogTest extends EventLogContract {
    @Override
    protected EventLog newLog(Clock clock) {
        return new InMemoryEventLog(clock);
    }
}
