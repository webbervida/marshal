/**
 * External anchors for the event log's hash chains.
 *
 * <p>The chain alone cannot catch an attacker who rewrites a payload <em>and recomputes every
 * later hash</em> (see {@link dev.marshal.store.TamperTool}). An anchor is a copy of a run's head
 * hash at some seq, held where that attacker cannot rewrite it and signed by someone else:
 *
 * <ul>
 *   <li>{@link dev.marshal.anchor.GitTagAnchor}: an SSH-signed annotated tag {@code
 *       marshal/<runId>/<seq>} in a git repository (pushable to a remote via {@link
 *       dev.marshal.anchor.TagPublisher});
 *   <li>{@link dev.marshal.anchor.TsaAnchor}: an RFC 3161 timestamp from a Time Stamping
 *       Authority. Only a SHA-256 imprint of the {@link dev.marshal.anchor.AnchorStatement} ever
 *       leaves the machine.
 * </ul>
 *
 * <p>Anchoring is a separate, networked step ({@link dev.marshal.anchor.Anchorer}); runs never wait
 * for it, and an anchor that cannot be made is recorded as {@code anchor.pending}, never as a run
 * failure. {@link dev.marshal.anchor.AnchorVerifier} compares every anchor with the current log; a
 * mismatch means the log was rewritten after anchoring and the caller must stop safely.
 */
package dev.marshal.anchor;
