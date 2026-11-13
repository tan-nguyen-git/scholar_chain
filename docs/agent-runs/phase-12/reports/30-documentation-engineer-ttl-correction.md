# Report 30: documentation-engineer, TTL attribute correction

Source: model output of the documentation-engineer subagent, assembled by the orchestrator (condensed). Handback number: 1. Brief: inline prompt (correct the TTL mismatch sentence in docs/storage.md:126 after the orchestrator read `DynamoItems.scala:87`). No hook block. Claims are the agent's reading; no code was run.

STATUS: COMPLETE. Files modified: docs/storage.md (line 126 only). The agent READ DynamoItems.scala lines 75-100 and 260-290 (`TimeToLiveAttribute = "expiresAt"`; `timeToLiveOf` reads the record field named by `table.ttlField`). docs/infrastructure.md had no such mismatch statement (its TTL mentions at lines 49 and 64 say `expiresAt`), so nothing changed there.

New sentence: "There is no name mismatch with Terraform: `expiresAtEpochSeconds` is the core record field name (the value of `OperationalTable.ttlField`, used to read the field from the record), while the stored DynamoDB attribute is `DynamoItems.TimeToLiveAttribute = "expiresAt"` (DynamoItems.scala line 87, and `timeToLiveOf` at lines 261 to 286), which equals the TTL attribute `expiresAt` in the Terraform dynamodb module (modules/dynamodb/main.tf line 31); all READ, not executed."

Assumptions: the agent did not re-read main.tf:31 itself (the orchestrator did: `ttl_attribute = "expiresAt"`). No link check (no links added).
