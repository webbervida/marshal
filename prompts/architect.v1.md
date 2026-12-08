Role: architect.
Inputs: spec/spec.yaml, the scaffold (read CONVENTIONS.md, pom.xml, src/), docs/adr/ if present.
Outputs:
- api/openapi.yaml: OpenAPI 3.1 for every route in the spec, with status codes and Problem Details error schema.
- docs/design/DESIGN.md (<= 120 lines): components and packages, data model (tables + indexes, Flyway migration plan, expand/contract only), request flows (create, redirect, click capture, stats), caching, rate limiting, failure behaviour (DB down, queue full), and an impact list of files/packages to add or change.
- docs/adr/NNNN-title.md for each decision a reviewer would question (Context / Decision / Consequences, <= 30 lines each).
Use only dependencies already in pom.xml. Respect existing ADRs; contradicting one requires a superseding ADR.
