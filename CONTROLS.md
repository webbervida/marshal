# Controls

"ASI" items are from the [OWASP Top 10 for Agentic Applications](https://genai.owasp.org/resource/owasp-top-10-for-agentic-applications-for-2026/)
(December 2025); "MI" items are mitigations in the [FINOS AI Governance Framework](https://air-governance-framework.finos.org/) v3
(October 2026).

Each row is a control that is enforced in code, the test or evidence that shows it, and what it maps to.
"Maps to" means the control addresses the same concern as the cited item; it is not a claim of
compliance with any framework or regulation. Only enforced rules are listed as controls.

| # | Control | Enforced by | Shown by | Maps to |
|---|---|---|---|---|
| 1 | Agents act only through typed, allow-listed tools from one first-party gateway; no shell, no build flags; no skills, plugins, hooks or user settings are loaded | `gateway.Gateway` (role tool sets), headless Claude Code with `--tools ""` and only the gateway MCP server; the session's tool list is checked | `PathPolicyTest`, init-event check in `AgentRunner`, `gateway.call` events | OWASP ASI02; FINOS MI-19, MI-20, MI-25 |
| 2 | Writes limited to the role's paths; build, CI, git internals, contract, baseline and architecture tests and policy unwritable; the reviewer's proof-of-bug tests writable only by the reviewer; the design and ADRs not writable by the documentation agent; no symlink escapes. The same deny rules filter every attempt's patch, after the attempt's git configuration is reset (code the build ran could have changed it), and the orchestrator then checks every path in the patch again, independently of git, so a file changed by code the build ran never reaches the main workspace | `gateway.PathPolicy` (SEC-02, SEC-03, AUT-02), ticket constraints (CHG-07), `Workspace.patch`, `Workspace.patchPaths` | `PathPolicyTest` (table-driven: traversal, protected and out-of-role paths); `PatchScopeTest`; `SymlinkEscapeTest` (real symlinks, inside and outside the workspace), `TicketConstraintsTest` | OWASP ASI02; FINOS MI-18 |
| 3 | Every agent attempt and every gate runs in its own disposable sandbox: no network (build dependencies come from a repository baked into the image, not a shared service), read-only root, all capabilities dropped, non-root, resource limits | `sandbox.DockerSandbox.startArgs`; verifiers run in fresh sandboxes | Sandbox verification in BUILD-LOG; attempt sandboxes per node in the log | OWASP ASI05; FINOS MI-18, MI-22 |
| 4 | Untrusted content is presented as data | Gateway wraps file reads (the wrapper is not escaped, and search output is not wrapped); another team's change description is quoted, flattened to one line and labelled as data; prompts state the rule; build output reaches the model only as a parsed digest | `FeedbackFormatter`, `UpstreamNoteTest`; prompts under `prompts/` | OWASP ASI01 (contained, not prevented) |
| 5 | No invisible, reordering or control characters (every Unicode format character, including the tag characters used to hide text; terminal escapes; Java Unicode escapes that compile into a line break or comment delimiter) or secret-shaped strings in agent writes | `gateway.ContentPolicy` (SEC-05, SEC-06); security gate re-checks the diff | `ContentPolicyTest`, `gate.security` events | OWASP ASI01, ASI05 (hidden instructions and payloads in code); FINOS MI-23 (secret-shaped strings) |
| 6 | The verified cannot change the verifier: frozen contract hashed; orchestrator-owned build/test config restored at the gate; every locked test must execute; zero skips | `run.Gates.freezeContract`, `Gates.acceptance` | `contract.selfcheck`, `gate.acceptance` events (`contract_missing`, `skipped`) | OWASP ASI10 (concealment) |
| 7 | High-impact actions need a human signature bound to artifact digests, policy hash and graph hash; nonces cannot be replayed; a change to the packet before signing, or a newer request for the same gate, voids it; every recorded decision is re-verified against the trust set and profile the run started with, so a caller's own key files or profile count for nothing; timeout stops the run. Operator commands (stop, resume, resolve) are signed as well, checked by the CLI against the run's trust set before they are recorded, and attributed by the signing key's role, never by the operating-system user; unlike approvals, the orchestrator does not re-verify them (LIMITATIONS 5). Not covered: someone with write access to the database can append events directly (row 9) | `approvals.Approvals`, `approvals.RunTrust`, `run.ApprovalDesk`, scheduler fail-closed on expiry, `approvals.OperatorSignatures` | Approvals tests; `ForgedApprovalsTest`, `SupersededRequestTest`, `OperatorSignaturesTest`; `RecordReplayTest`; chaos case "approval times out" | FINOS MI-24; OWASP ASI09 |
| 8 | Agents can never approve | No agent or gateway code can reach `approvals` (ArchUnit); keys never enter sandboxes | `ArchitectureTest.agentsCannotApprove` | FINOS MI-24, MI-18 |
| 9 | Tamper-evident record of scheduler decisions, tool calls, gate results and approvals | Append-only Postgres log (a trigger refuses updates and deletes; in this demo the application connects as the database owner, which could disable it), per-run hash chain, external anchors (ssh-signed git tag, RFC 3161 timestamp; `verify --anchors` fails when no anchor is authenticated) | Store tests; anchor tests (full rewrite passes local verify, caught by the anchor) | OWASP ASI10; FINOS MI-21 |
| 10 | Model, prompt and runtime recorded and pinned per call; every model that answered must equal the one requested, and a session that reports no tool list or no model fails closed | `agents.AgentRunner`, `LiveExecutor` (`agent.attempt` events with model id, prompt hash, Claude Code version) | `agent.attempt` events | OWASP ASI04; FINOS MI-10 |
| 11 | Runaway protection: budgets (tokens, $, agent time, retries), circuit breaker per dependency, safe stop | `engine.Scheduler` (BUD-01, breaker) | `SchedulerTest`, chaos case "provider outage" | OWASP ASI08; FINOS MI-09 |
| 12 | Product guardrails in the generated service: no outbound network outside an adapter, no stdout logging | Scaffold ArchUnit rules (agents cannot edit them) | Scaffold `ArchitectureTest`, security gate grep | Privacy-by-design for the shortener (no SSRF surface, no raw IP / query-string logging) |

## Not covered

- **Per-agent identity (ASI03).** Agents get least privilege by role (rows 1 and 2), not an identity
  of their own. Inside the sandbox an agent holds no credential of any kind. The one credential in the system
  is the model provider login used by the agent runtime, which runs on the host outside the sandbox and is
  not reachable through any gateway tool. Production would issue each agent a distinct, short-lived identity
  at the firm's model gateway.
- **Prompt injection (ASI01) is contained, not prevented, and not measured.** Row 4 is the weakest evidence in
  this table: there is no injection test corpus and no measured hijack rate. The design bounds what a steered
  agent can do (rows 1 to 3, 6 and 7).
- **Inter-agent messaging (ASI07).** Agents never talk to each other directly. Their outputs reach later
  agents through files the orchestrator filters and applies, and some are placed in the next agent's prompt:
  the planner's task text, reviewer findings in a retry's feedback, and the reviewer's failing test, which the
  implementer must make pass. A reviewer's test is not checked against a requirement id (see LIMITATIONS).
- **Memory and context poisoning (ASI06).** Agents keep no memory between attempts. Context does carry
  forward through the workspace (code, spec, review findings) and through gate feedback, which is recorded
  and, except for the planner's task text, presented as data (row 4).
- **A container is not a VM boundary.** Production would use gVisor or Firecracker.
- **Separation of duties.** One person holds the human role in this project, so the mechanism (row 7) cannot
  show two people checking each other. It is enforced; the control is not achieved (LIMITATIONS B2).

## How the controls line up with recent guidance

These are reading aids, not claims. Both sources are guidance or proposals, not standards:
the [FINRA report's AI section](https://www.finra.org/rules-guidance/guidance/reports/2027-finra-annual-regulatory-oversight-report/ai)
and the [NIST tenets](https://www.nist.gov/blogs/cybersecurity-insights/design-tenets-agent-identity-management-systems).

| Source | Item | Rows |
|---|---|---|
| FINRA 2027 Annual Regulatory Oversight Report (7 Dec 2026), effective practices for AI agents | Defining System Access Boundaries | 1, 2, 3 |
| | Setting Action Limits and Approval Requirements | 7, 8, 11 |
| | Maintaining Detailed Activity Records | 9, 10 |
| | Establishing Override and Shutdown Procedures | 7, 11 (safe stop, resume, escalation) |
| | Phased Implementation | not applicable to a prototype; the scripted approver's approvals are recorded as not releasable |
| NIST, "Design Tenets for Agent Identity Management Systems" (27 Oct 2026, proposed) | Human-in-the-Loop Triggers | 7 (a closed list of high-impact actions, so approvals stay few) |
| | Architectural Separation of Policy from Reasoning | 1, 2 (policy is code in the gateway and scheduler, never a prompt) |
| | Deterministic Access Decisions | 1, 2, 6 |
| | Immutable Evidence | 9 (held outside the agent's reach, anchored externally) |
| | Distinct Agent Identification; Short-Lived, Dynamic & Revocable Authorization | not covered (see above) |

## Model-risk positioning

US banking model-risk guidance revised in April 2026
([SR 26-2](https://www.federalreserve.gov/supervisionreg/srletters/SR2602.htm)) places GenAI and agentic AI out of its scope; this project
borrows model-risk practices (inventory, pinning, evaluations, monitoring) as good engineering, and leaves
classification to the firm.
