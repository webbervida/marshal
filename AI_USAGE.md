# AI usage

This project is about supervising AI agents, and it was itself built with AI assistance. Who did what:

| Part | Tool | Human role |
|---|---|---|
| Orchestrator, gateway, gates, tests, docs | Claude Code (Opus 5.5), including parallel sub-agents for the event store, approvals/anchors and metrics/evidence | Claude Code wrote the code and the first drafts of the docs under my direction. I set the architecture, the gates and approval model, the scope and the major trade-offs, and reviewed those parts and the decisions recorded in `BUILD-LOG.md` (for example: ship the brownfield chain with its design-history defect disclosed instead of re-running; "adapt and disclose" for an upstream collision; add a reviewed single-agent arm after an adversarial review). I have not read every line of the roughly 17,000 lines of orchestrator code. Routine run decisions during development (stops, resumes, escalation retries) were made by the agent operating the runs, and BUILD-LOG lists each one |
| Agents inside Marshal runs | Claude Code headless (Opus 5.5 for analysis, design, planning, contract and implementation; Sonnet 5.5 for review and docs) | In Scenario C's answered run (`c-1`) I answered the clarifying questions and made every decision: I signed each approval, the rejection, both contract amendments, the escalation decisions and the release with my own key. Claude Code drafted the wording of the rejection, the amendments and the notes at my request, and showed me a fictional sample of the answers file for its structure. In Scenarios A and B approvals were signed by the scripted CI approver (labelled NOT HUMAN), clarifying questions went unanswered and the labelled defaults applied. `make demo` puts a person at each gate |
| Operating the runs during development (stop, resume, resolve an escalation) | The same Claude Code session, through the CLI | Disclosed per decision in `BUILD-LOG.md`; recorded under the operating-system user |
| Hidden holdout tests | Drafted by Claude Code against the ticket only; agents inside runs never see them | Not read line by line by the owner; a test that asks for more than the ticket would make the holdout stricter for every arm alike |

`BUILD-LOG.md` records what was built, by date, what went wrong and how it was fixed. Every Marshal run
records the model that answered each call, the prompt hash and the Claude Code version.
