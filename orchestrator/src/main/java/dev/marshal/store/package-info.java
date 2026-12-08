/**
 * Marshal's tamper-evident event log.
 *
 * <p>Every run has its own hash chain: each {@link dev.marshal.store.Event} commits to its header
 * fields, to the SHA-256 of its canonical payload, and to the hash of the event before it. {@link
 * dev.marshal.store.EventLog#verify(String)} recomputes the chain and reports the first break.
 *
 * <p>Threat model, stated plainly: the chain detects edits made by anyone who does not recompute
 * the hashes that follow the edit. An attacker with table-owner rights can disable the
 * append-only triggers and rewrite a payload <em>and every later hash</em> (see {@link
 * dev.marshal.store.TamperTool}); such a chain verifies cleanly. Only an anchor held outside the
 * database (a published or countersigned head hash) can catch that. In production the application
 * role therefore owns nothing and holds only {@code INSERT} and {@code SELECT}.
 */
package dev.marshal.store;
