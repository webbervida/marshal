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
Read HOUSE-RULES.md and any platform catalog in the repository first if they exist; reuse platform capabilities instead of building them.
Rules: 3 to 5 tasks, each a vertical slice that leaves the build green. Every REQ is covered by exactly one task. The last task must make the full contract pass.
