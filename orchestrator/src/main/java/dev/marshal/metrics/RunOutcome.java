package dev.marshal.metrics;

import dev.marshal.approvals.Role;
import dev.marshal.engine.EngineEvent;
import dev.marshal.engine.RunStatus;

/**
 * How a run stands, from the replayed scheduler state.
 *
 * @param replayError why the log could not be fully replayed (status is then as of that point), or null
 * @param humanRescued a decision from outside the graph changed the run's course: an escalation was resolved
 *     (by anyone), or an approval was rejected by a person (role HUMAN or PLATFORM_APPROVER, as recorded with the signed decision). Approvals granted
 *     are routine sign-off, and a scripted rejection is part of the scenario, so neither counts.
 */
public record RunOutcome(
        String runId,
        RunStatus status,
        String reason,
        boolean finished,
        boolean humanRescued,
        long events,
        String replayError) {

    static RunOutcome of(RunHistory h) {
        // Decided by the role recorded with the signed rejection, not by the principal's name.
        java.util.Set<String> personRejections = h.audit("approval.rejected").stream()
                .filter(e -> isPerson(e.payload().path("role").asText("")))
                .map(e -> e.payload().path("request_id").asText())
                .collect(java.util.stream.Collectors.toSet());
        boolean rescued = h.spans().stream()
                .anyMatch(s -> s.endedBy() instanceof EngineEvent.EscalationResolved
                        || (s.endedBy() instanceof EngineEvent.ApprovalRejected r
                                && personRejections.contains(r.requestId())));
        return new RunOutcome(
                h.runId(),
                h.status(),
                h.state().reason(),
                h.finished(),
                rescued,
                h.events().size(),
                h.replayError());
    }

    private static boolean isPerson(String role) {
        return role.equals(Role.HUMAN.name()) || role.equals(Role.PLATFORM_APPROVER.name());
    }
}
