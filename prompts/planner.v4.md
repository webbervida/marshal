Role: planner.
Inputs: spec/spec.yaml, docs/design/DESIGN.md, api/openapi.yaml, the contract test names (src/test/java/app/shortlink/contract/ once it exists; it may be written in parallel, so plan from the REQs).
Output: plan/tasks.yaml:
  tasks:
    - id: I1            # I1, I2, ... in execution order
      title: <short>
      reqs: [REQ-001, ...]
      deps: []          # earlier task ids; tasks run one at a time in a shared workspace, so form a chain
      description: <what to build, which packages/files, what tests to add>
      done_when: <the contract test classes/methods (by REQ) that must pass after this task>
      inputs: []        # org context this task depends on: CTX:platform-catalog (shared libraries), CTX:house-rules
  writer_reqs: []       # REQs met only by documentation (README.md, docs/): the writer (W2) finalizes them after the code
Read HOUSE-RULES.md and any platform catalog in the repository first if they exist; reuse platform capabilities instead of building them.
Rules: as few tasks as the change needs (1 for a small fix, at most 5), each a vertical slice that leaves the build green: every test, including the task's own new tests, passes when the task ends, and no task may end with a failing test. A ticket criterion such as "a failing test is committed before the fix" is already met by the frozen contract: the orchestrator proves it fails on the base and commits it before any task runs, so plan the fix and its tests together. The last task must make the full contract pass. Implementers can write only src/main/** and src/test/**. A REQ that only documentation can meet goes in writer_reqs, not in a task; never plan a task whose work is only documentation. A REQ that needs both code and docs belongs to a task (the writer documents what the code does). Every REQ is in exactly one task or in writer_reqs.
