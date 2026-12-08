# ADR-007: Agents run on Claude Code in non-interactive mode with the gateway as their only tool

**Status:** accepted

**Context.** An enterprise with Claude Code licences would run agents the same way. The risk is that
the agent runtime brings its own tools (shell, file edit) that bypass policy.

**Decision.** `claude -p` (non-interactive mode, formerly called headless) with `--tools ""` (no built-in tools), `--strict-mcp-config` with only the
Marshal gateway, `--setting-sources project` from an empty working directory (no user settings or
hooks), our own `--system-prompt`, a pinned model and effort per role, no fallback model, and
`stream-json` output captured. The session's init event lists the tools it received; a mismatch fails
the attempt. The Anthropic API is an alternate provider behind the same interface.

**Why not the runtime's own permission modes.** Claude Code can decide for itself which actions need
approval (its auto mode uses a classifier). That is a probabilistic control inside the thing being
controlled. Here the runtime has no built-in tools at all, so there is nothing for it to permit: every
action is a gateway call, and the gateway's decision is deterministic code.

**Consequences.** Every action an agent takes is typed, policy-checked, sandboxed and logged.
Sampling temperature cannot be set through Claude Code; reproducibility comes from replaying recorded
runs, and run-to-run variance is reported rather than hidden.
