# ADR-004: Risk-tiered, signed, digest-bound approvals

**Status:** accepted

**Context.** Approving every step produces rubber-stamping; approving nothing removes the human. A
click-to-approve flag in a database can be forged by anyone who can write to it.

**Decision.** A closed list of high-impact actions needs a human (spec + contract approval, contract
change after freeze, breaking API change, destructive migration, dependency change, policy override,
budget extension, release sign-off, policy bundle change); everything else is automatic inside the
sandbox. An approval is an `ssh-keygen -Y sign` signature over the request's artifact digests, the
policy bundle hash, the graph hash, a nonce, the decision and the reason, checked against a trust set of
principals and roles. Any changed digest voids it; a used nonce cannot be replayed; an expired request
stops the run safely. Roles: HUMAN, PLATFORM_APPROVER, DEMO_HUMAN (grader demo, non-releasable),
CI_SCRIPTED_NOT_HUMAN (unattended trials, non-releasable). Agents have no access to keys or to the
approvals package (enforced by ArchUnit).

**Consequences.** One person operates every role in this project, so separation of duties is shown as
a mechanism, not an achieved control (stated in LIMITATIONS).
