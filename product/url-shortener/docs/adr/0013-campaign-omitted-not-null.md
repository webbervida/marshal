# 0013: An absent campaign is omitted from link responses, not rendered as null

## Context
`expiresAt` is rendered as JSON `null` when absent (existing contract). For `campaign`, Q3 requires omission so
existing payloads stay byte-identical (REQ-009) and consumers that strictly compare bodies keep passing.

## Decision
- `LinkResponse` and `LinkDetailsResponse` get a last component `campaign` annotated
  `@JsonInclude(JsonInclude.Include.NON_NULL)` on that component only; `expiresAt` keeps explicit null.
- The domain hands the api a `Link` whose campaign is null when the flag is off (`CampaignPolicy.visible`), so the
  response records hold no flag logic and the controller constructor does not change.
- `CampaignStatsResponse` always renders all four fields (empty lists, zeros), since it is a new shape.

## Consequences
- Two null conventions coexist in one payload; the OpenAPI schema states which applies to each field.
- A global `NON_NULL` setting is avoided because it would drop `expiresAt: null` and break the existing contract.
