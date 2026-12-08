# 0003 In-memory bounded click queue, at-most-once, batched writes

## Context
REQ-028/029: recording a click must never slow down or fail a redirect; clicks go through a bounded queue with
batched writes, and dropped clicks are counted in `shortlink.clicks.dropped`. Stats must show a click within 5 s.

## Decision
- `analytics/ClickQueue` uses an `ArrayBlockingQueue` (capacity `shortlink.clicks.queue-capacity`, default 10000).
  `offer` never blocks; if the queue is full the counter goes up by 1.
- `analytics/ClickBatchWriter` is a SmartLifecycle with one virtual thread: `poll(flush-interval=1s)`, then `drainTo`
  up to `batch-size` (500), then one JDBC batch insert. If the write fails, the batch is dropped, the counter goes up
  by the batch size, and a WARN with only the count is logged. On graceful shutdown the queue is drained once.
- The click event is built in the request thread with no I/O, and the redirect code wraps capture in a catch-all.

## Consequences
- Delivery is at most once: a crash or a long DB outage loses clicks. Analytics are approximate, and the counter
  shows how many were lost.
- No durable outbox. That would put a DB write back on the redirect path, which REQ-028 forbids.
- Each instance has its own queue; per-instance memory is bounded at roughly capacity × event size (~2 MB).
