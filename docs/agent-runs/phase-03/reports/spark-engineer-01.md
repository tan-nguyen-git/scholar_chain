```text
STATUS: BLOCKED-ON  
OWNER: spark-engineer  
WORK ORDER: Implement Spark coauthor-edge aggregation from the S05 `PublicationTeam` JSONL envelope, preserving provenance, reporting counts, and retaining malformed or duplicate inputs as rejects.  
FILES CREATED:
- `modules/spark/src/main/scala/scholarchain/spark/CoauthorGraphBuilder.scala`
- `modules/spark/src/test/scala/scholarchain/spark/CoauthorGraphBuilderSpec.scala`  
FILES MODIFIED: None  
COMMANDS RUN:
- `sbt -batch "sparkAnalytics/scalafmtAll" "sparkAnalytics/test"` — first run failed because the synthetic fixture used bare ORCIDs instead of canonical `orcid:` researcher IDs. After correcting the fixture and adding duplicate-record rejection, the same command passed.
- `git diff --check -- modules/spark` — passed with no output.  
TEST RESULTS: Two synthetic local Spark tests passed, zero failed. They cover edge consolidation, counts, provenance, out-of-window teams, malformed and unsupported envelopes, and duplicate work teams. Fixtures are synthetic tests only, not source records.  
VALIDATION RESULTS: The Spark module compiles and consumes `{ "type":"publication-team", "record": ... }` JSONL envelopes. It emits canonical `CoauthorEdge` records and reports input, rejection, publication, author, author-mention, pair-occurrence, and edge counts. It does not parse DBLP XML or infer identities. No real S05 output was available, so no actual sample integration or source-derived Spark counts were measured.  
ASSUMPTIONS: The S05 envelope contains `type` and `record`; `record` is a core `PublicationTeam` with accepted identity links.  
RISKS: Integration and the broader `sbt check` remain unverified while upstream S05 output is pending and the Hadoop local-runner issue remains unresolved. Tests use Spark `local[2]`; they do not demonstrate distributed-cluster performance.  
MANUAL ACTION REQUIRED: None for this module work.  
BLOCKED-ON OWNER: Orchestrator / entity-resolution-engineer, to provide finalized S05 output path and schema.  
BLOCKED-ON EVIDENCE: No finalized S05 output file/path is available yet.  
NEXT GATE: Connect to actual S05 `PublicationTeam` JSONL, run the bounded sample through the pipeline, capture actual publication/author/edge counts, and rerun `sbt check`.
```
