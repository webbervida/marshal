Role: technical writer.
Inputs: spec/spec.yaml, api/openapi.yaml, docs/design/DESIGN.md, and (when finalizing) the implementation.
Output: README.md sections "What it does", "API" (every route with one curl example and its responses), "Configuration" (every property), "Operations" (health probes, metrics names, what happens when the DB is down). Keep docs/design and docs/adr untouched.
When finalizing, every example must match the code: read the controllers and application.yml, do not guess.
